package com.lisekmovie.android.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.MainActivity
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.Download
import com.lisekmovie.android.data.DownloadStatus
import com.lisekmovie.android.data.DownloadStore
import com.lisekmovie.android.data.OfflineSubtitle
import com.lisekmovie.android.data.PlaybackProgress
import com.lisekmovie.android.data.StartRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Downloads the queue of the signed-in server one file at a time, in the foreground
 * with a progress notification. A broken transfer resumes from the end of its
 * partial file (HTTP Range) with a fresh download ticket.
 */
class DownloadService : Service() {
    private val app get() = application as LisekApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    // Notifications in the app's language (the account's), not only the device's.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(getString(R.string.download_preparing), null, 0f),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isActive != true) {
            worker = scope.launch {
                try {
                    while (true) {
                        val server = app.session.value?.server?.id ?: break
                        val next = app.offline.store.all.value
                            .filter { it.serverId == server && it.status == DownloadStatus.Queued }
                            .minByOrNull { it.addedAt } ?: break
                        run(next)
                    }
                } finally {
                    withContext(Dispatchers.Main) {
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15+: a data transfer may run 6 hours a day; the rest waits for the next start. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        worker?.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        // A download cut off here goes on from its partial file next time.
        app.offline.store.all.value.filter { it.status == DownloadStatus.Running }.forEach { d ->
            app.offline.store.update(d.itemId, d.serverId) { it.copy(status = DownloadStatus.Queued) }
        }
        super.onDestroy()
    }

    private suspend fun run(start: Download) {
        val store = app.offline.store
        val key = start.itemId to start.serverId
        fun update(change: (Download) -> Download) = store.update(key.first, key.second, change)
        var d = update { it.copy(status = DownloadStatus.Running, error = null) } ?: return
        try {
            val ticket = app.api.downloadTicket(d.itemId)
            d = update { it.copy(fileName = ticket.fileName.ifEmpty { it.fileName }, sizeBytes = ticket.sizeBytes) } ?: return
            val url = app.api.absolute(ticket.url) ?: throw ApiException(401, "missing_token")
            val target = store.video(d)
            if (!target.exists()) transfer(d, url, target) ?: return
            d = update { it.copy(downloadedBytes = target.length()) } ?: return
            saveExtras(d)
            update { it.copy(status = DownloadStatus.Done, downloadedBytes = target.length()) }
            notifyDone(d)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            val waiting = e.status == 0 || e.status == 401 || e.status >= 500
            update { it.copy(status = if (waiting) DownloadStatus.Waiting else DownloadStatus.Failed, error = e.code) }
        } catch (e: IOException) {
            // Connection lost mid-file: goes on when the network is back.
            update { it.copy(status = DownloadStatus.Waiting) }
        }
    }

    /** Fetches the file into `<target>.part`, then renames it. Null when the download was deleted meanwhile. */
    private suspend fun transfer(d: Download, url: String, target: File): Unit? {
        val store = app.offline.store
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var have = if (part.exists()) part.length() else 0L
        if (d.sizeBytes in 1 until have) {
            part.delete()
            have = 0
        }
        if (d.sizeBytes in 1..have) {
            return finish(part, target)
        }
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        val response = try {
            app.http.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException.unreachable(e)
        }
        response.use { r ->
            when {
                r.code == 416 && have > 0 -> {
                    // The partial file does not fit the server's: start over.
                    part.delete()
                    return transfer(d, url, target)
                }
                !r.isSuccessful -> throw ApiException(r.code, if (r.code == 403) "downloads_disabled" else null)
            }
            val append = r.code == 206 && have > 0
            if (!append) have = 0
            val body = r.body ?: throw IOException("empty")
            var lastUpdate = 0L
            FileOutputStream(part, append).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        have += read
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate >= 1000) {
                            lastUpdate = now
                            // Deleted from the list while downloading: stop and leave no file.
                            val current = store.update(d.itemId, d.serverId) { it.copy(downloadedBytes = have) }
                            if (current == null) {
                                out.close()
                                store.folder(d.serverId, d.itemId).deleteRecursively()
                                return null
                            }
                            showProgress(current)
                        }
                    }
                }
            }
        }
        if (store.get(d.itemId, d.serverId) == null) {
            store.folder(d.serverId, d.itemId).deleteRecursively()
            return null
        }
        if (d.sizeBytes > 0 && part.length() < d.sizeBytes) throw IOException("short")
        return finish(part, target)
    }

    private fun finish(part: File, target: File) {
        if (!part.renameTo(target)) {
            target.delete()
            if (!part.renameTo(target)) throw IOException("rename")
        }
    }

    /**
     * Poster, external subtitles and the resume point. Best effort: the video plays
     * without them. External subtitles are only given out by a playback session, so
     * one is started and stopped at once at the server's own resume point.
     */
    private suspend fun saveExtras(d: Download) {
        val store = app.offline.store
        if (d.imagePath.isNotBlank()) runCatching { app.api.download(d.imagePath, store.poster(d)) }
        val details = runCatching { app.api.itemDetails(d.itemId) }.getOrNull()
        val hasExternal = details?.subtitleTracks?.any { it.external } == true
        if (hasExternal) {
            val session = runCatching {
                app.api.startPlayback(d.itemId, StartRequest(client = Capabilities.detect(this)))
            }.getOrNull()
            if (session != null) {
                val saved = mutableListOf<OfflineSubtitle>()
                session.subtitleTracks.filter { it.external && !it.url.isNullOrBlank() }.forEachIndexed { n, track ->
                    val name = "sub_$n.vtt"
                    val ok = runCatching {
                        val url = app.api.absolute(track.url!!) ?: error("no session")
                        app.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                            if (!r.isSuccessful) error("HTTP ${r.code}")
                            store.subtitle(d, name).outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
                        }
                    }.isSuccess
                    if (ok) saved += OfflineSubtitle(name, track.language, track.title, track.forced, track.isDefault)
                }
                runCatching {
                    app.api.reportProgress(
                        PlaybackProgress(session.sessionId, session.positionSeconds, session.durationSeconds ?: 0.0, paused = true, event = "stop"),
                    )
                }
                store.update(d.itemId, d.serverId) {
                    it.copy(
                        subtitles = saved,
                        durationSeconds = session.durationSeconds ?: it.durationSeconds,
                        positionSeconds = if (it.pendingSync) it.positionSeconds else session.positionSeconds,
                    )
                }
                return
            }
        }
        // No session needed: the resume point comes from the viewer's list.
        val state = runCatching { app.api.watchStateOf(d.itemId) }.getOrNull()
        store.update(d.itemId, d.serverId) {
            it.copy(
                durationSeconds = state?.durationSeconds ?: details?.runtimeMinutes?.let { m -> m * 60.0 } ?: it.durationSeconds,
                positionSeconds = if (it.pendingSync || state == null) it.positionSeconds else state.positionSeconds,
            )
        }
    }

    // ---- notification -------------------------------------------------------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.downloads_title), NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun label(d: Download): String =
        listOfNotNull(d.seriesTitle, d.episodeCode, d.title.takeIf { it.isNotBlank() }).joinToString(" · ")

    private fun showProgress(d: Download) {
        val text = getString(
            R.string.download_progress,
            DownloadStore.formatSize(d.downloadedBytes),
            DownloadStore.formatSize(d.sizeBytes),
        )
        post(NOTIFICATION_ID, notification(label(d), text, d.fraction))
    }

    private fun notifyDone(d: Download) {
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_done))
            .setContentText(label(d))
            .setContentIntent(openDownloads())
            .setAutoCancel(true)
            .build()
        post(d.itemId.hashCode(), n)
    }

    private fun notification(title: String, text: String?, fraction: Float) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text) }
            .setProgress(100, (fraction * 100).toInt(), fraction <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openDownloads())
            .build()

    private fun post(id: Int, notification: android.app.Notification) {
        // Without the notification permission (Android 13+) the download still runs, unseen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching { NotificationManagerCompat.from(this).notify(id, notification) }
    }

    private fun openDownloads(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 4100
    }
}
