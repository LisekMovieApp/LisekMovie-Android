package com.lisekmovie.android.tv

import android.annotation.SuppressLint
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.MainActivity
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.data.WatchState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.security.SecureRandom

/**
 * The app on the Android TV home screen:
 *
 * - **Watch Next** ("Continue watching" of the launcher): the films and episodes in progress,
 *   with their place, opening straight in the player;
 * - **the app's channel** (launchers that show channels): the server's Top 10, opening the details page.
 *
 * The launcher cannot send the session header, so the pictures are copied into this app's
 * cache and served by [ArtworkProvider]. Links are `lisekmovie://play/{id}` and
 * `lisekmovie://details/{id}`; [MainActivity] opens them once a server is signed in.
 */
// The builders and columns of tvprovider 1.0.0 are its documented API, but carry a library-group
// restriction by mistake; written by hand the same rows are refused by the TV provider.
@SuppressLint("RestrictedApi")
object TvHome {
    private const val TAG = "TvHome"
    private const val PREFS = "lisek_tv_home"
    private const val LOGO_PX = 240
    private const val KEY_CHANNEL = "channel_id"
    private const val KEY_CHANNEL_ITEMS = "channel_items_2"
    private const val MAX_WATCH_NEXT = 12
    private const val MAX_CHANNEL = 10

    private fun supported(context: Context): Boolean = Build.VERSION.SDK_INT >= 26 && Capabilities.isTv(context)

    /** Brings Watch Next and the channel up to date with the home page; errors are ignored. */
    suspend fun update(app: LisekApp, inProgress: List<WatchState>, picks: List<MediaItem>) {
        if (!supported(app)) return
        withContext(Dispatchers.IO) {
            runCatching { watchNext(app, inProgress.take(MAX_WATCH_NEXT)) }.onFailure { Log.w(TAG, "Watch Next", it) }
            runCatching { channel(app, picks.filterNot { it.isCollection }.take(MAX_CHANNEL)) }.onFailure { Log.w(TAG, "channel", it) }
            ArtworkProvider.removeOld(app)
        }
    }

    /** Signed out: nothing of that server stays on the home screen. */
    fun clear(context: Context) {
        if (!supported(context)) return
        runCatching { context.contentResolver.delete(TvContractCompat.WatchNextPrograms.CONTENT_URI, null, null) }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val channel = prefs.getLong(KEY_CHANNEL, -1)
        if (channel >= 0) {
            runCatching { context.contentResolver.delete(TvContractCompat.buildPreviewProgramsUriForChannel(channel), null, null) }
        }
        prefs.edit { remove(KEY_CHANNEL_ITEMS) }
        ArtworkProvider.folder(context).listFiles()?.forEach { it.delete() }
    }

    private fun intent(context: Context, kind: String, id: String) =
        Intent(Intent.ACTION_VIEW, "${MainActivity.LINK_SCHEME}://$kind/$id".toUri()).setClass(context, MainActivity::class.java)

    private fun watchNext(app: LisekApp, entries: List<WatchState>) {
        val resolver = app.contentResolver
        // The launcher lists only this app's own rows.
        data class Row(val id: Long, val browsable: Boolean, val position: Long)
        val rows = mutableMapOf<String, Row>()
        resolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, WatchNextProgram.PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val program = WatchNextProgram.fromCursor(c)
                val key = program.internalProviderId ?: continue
                rows[key] = Row(program.id, program.isBrowsable, program.lastPlaybackPositionMillis.toLong())
            }
        }
        val now = System.currentTimeMillis()
        entries.forEachIndexed { index, entry ->
            val position = (entry.positionSeconds * 1000).toLong()
            val existing = rows.remove(entry.id)
            // Removed by the user from "Continue watching": back only once the place changes.
            if (existing != null && !existing.browsable && existing.position == position) return@forEachIndexed
            val art = ArtworkProvider.fetch(app, "${entry.id}-wide", "/api/media/${entry.id}/backdrop")
            val episode = entry.season != null && entry.episode != null
            val builder = WatchNextProgram.Builder()
                .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                .setType(if (episode) TvContractCompat.PreviewPrograms.TYPE_TV_EPISODE else TvContractCompat.PreviewPrograms.TYPE_MOVIE)
                .setTitle(entry.title)
                .setLastEngagementTimeUtcMillis(now - index * 1000L)
                .setLastPlaybackPositionMillis(position.toInt())
                .setDurationMillis(((entry.durationSeconds ?: 0.0) * 1000).toInt())
                .setIntent(intent(app, "play", entry.id))
                .setInternalProviderId(entry.id)
                .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9)
            if (episode) {
                builder.setSeasonNumber(entry.season!!).setEpisodeNumber(entry.episode!!)
            }
            art?.let { builder.setPosterArtUri(it) }
            val values: ContentValues = builder.build().toContentValues()
            if (existing != null) {
                resolver.update(TvContractCompat.buildWatchNextProgramUri(existing.id), values, null, null)
            } else {
                resolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, values)
            }
        }
        // Finished or no longer in progress.
        rows.values.forEach { resolver.delete(TvContractCompat.buildWatchNextProgramUri(it.id), null, null) }
    }

    private fun channel(app: LisekApp, items: List<MediaItem>) {
        if (items.isEmpty()) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val helper = PreviewChannelHelper(app)
        var channelId = prefs.getLong(KEY_CHANNEL, -1)
        // The app's own channels (the launcher lists no others); one is kept.
        val own = mutableMapOf<Long, String?>()
        val columns = arrayOf(TvContractCompat.Channels._ID, TvContractCompat.Channels.COLUMN_DISPLAY_NAME)
        app.contentResolver.query(TvContractCompat.Channels.CONTENT_URI, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) own[c.getLong(0)] = c.getString(1)
        }
        if (channelId !in own) channelId = -1
        val name = app.getString(R.string.tv_channel_name)
        // Made by an older version, or in another language.
        if (channelId >= 0 && own[channelId] != name) {
            val values = ContentValues().apply { put(TvContractCompat.Channels.COLUMN_DISPLAY_NAME, name) }
            app.contentResolver.update(TvContractCompat.buildChannelUri(channelId), values, null, null)
        }
        own.keys.filter { it != channelId }.forEach { app.contentResolver.delete(TvContractCompat.buildChannelUri(it), null, null) }
        if (channelId < 0) {
            // The icon is adaptive (layers in XML), so it has to be drawn; without a logo there is no channel.
            val logo = ContextCompat.getDrawable(app, R.mipmap.ic_launcher)?.toBitmap(LOGO_PX, LOGO_PX)
            val channel = PreviewChannel.Builder()
                .setDisplayName(name)
                .setAppLinkIntent(Intent(app, MainActivity::class.java))
                .setInternalProviderId("top10")
                .apply { if (logo != null) setLogo(logo) }
                .build()
            channelId = helper.publishChannel(channel)
            prefs.edit { putLong(KEY_CHANNEL, channelId).remove(KEY_CHANNEL_ITEMS) }
            // The app's first channel goes on the home screen without asking.
            runCatching { TvContractCompat.requestChannelBrowsable(app, channelId) }
        }
        val ids = items.joinToString(",") { it.id }
        if (prefs.getString(KEY_CHANNEL_ITEMS, null) == ids) return
        app.contentResolver.delete(TvContractCompat.buildPreviewProgramsUriForChannel(channelId), null, null)
        items.forEachIndexed { index, item ->
            val art = ArtworkProvider.fetch(app, "${item.id}-poster", item.posterUrl.ifEmpty { "/api/media/${item.id}/poster" })
            val program = PreviewProgram.Builder()
                .setChannelId(channelId)
                .setType(if (item.isSeries) TvContractCompat.PreviewPrograms.TYPE_TV_SERIES else TvContractCompat.PreviewPrograms.TYPE_MOVIE)
                .setTitle(item.title)
                .setDescription(item.overview?.take(200))
                .setReleaseDate(item.year?.toString())
                .setWeight(MAX_CHANNEL - index)
                .setIntent(intent(app, "details", item.id))
                .setInternalProviderId(item.id)
                .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_MOVIE_POSTER)
                .apply { art?.let { setPosterArtUri(it) } }
                .build()
            helper.publishPreviewProgram(program)
        }
        prefs.edit { putString(KEY_CHANNEL_ITEMS, ids) }
    }
}
/**
 * Pictures for the TV launcher (Watch Next, the channel), which cannot sign in to the server:
 * copies of posters and backdrops in this app's cache, read-only, by name.
 *
 * The launcher has to be able to read them, and so can any other app that knows a name.
 * So a name says nothing and cannot be guessed: it is a hash of the item's id with a secret
 * of this installation ([ArtworkNames]).
 */
class ArtworkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        val context = context ?: throw FileNotFoundException()
        val name = uri.lastPathSegment?.takeIf { NAME.matches(it) } ?: throw FileNotFoundException()
        val file = File(folder(context), "$name.jpg")
        if (!file.isFile) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        private val NAME = Regex("[A-Za-z0-9_-]{1,80}")
        private const val MAX_AGE = 24L * 3600 * 1000

        fun folder(context: Context) = File(context.cacheDir, "tv_art").apply { mkdirs() }

        /** Pictures of versions before 0.4.6, named after the items; nothing links to them any more. */
        fun removeOld(context: Context) {
            folder(context).listFiles()?.filterNot { ArtworkNames.isName(it.nameWithoutExtension) }?.forEach { it.delete() }
        }

        /** Made once and kept, so the addresses given to the launcher stay the same. */
        private fun secret(context: Context): ByteArray {
            val prefs = context.getSharedPreferences("tv_art", Context.MODE_PRIVATE)
            prefs.getString("secret", null)?.let { return Base64.decode(it, Base64.NO_WRAP) }
            val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
            prefs.edit { putString("secret", Base64.encodeToString(secret, Base64.NO_WRAP)) }
            return secret
        }

        /** Downloads [path] from the signed-in server (once a day) and returns its content:// address. */
        fun fetch(app: LisekApp, item: String, path: String): Uri? {
            if (!NAME.matches(item)) return null
            val name = ArtworkNames.of(secret(app), item)
            val file = File(folder(app), "$name.jpg")
            if (!file.isFile || System.currentTimeMillis() - file.lastModified() > MAX_AGE) {
                val url = app.api.absolute(path) ?: return null
                val ok = runCatching {
                    app.mediaHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
                        val body = r.body
                        if (!r.isSuccessful || body == null) return@use false
                        val part = File(file.path + ".part")
                        part.outputStream().use { body.byteStream().copyTo(it) }
                        part.renameTo(file)
                    }
                }.getOrDefault(false)
                if (!ok && !file.isFile) return null
            }
            return "content://${app.packageName}.artwork/$name".toUri()
        }
    }
}
