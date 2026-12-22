package com.lisekmovie.android.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.remote.VideoScreen
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.DownloadStatus
import com.lisekmovie.android.data.PlaybackPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plays a downloaded film or episode from the phone's storage, with its saved
 * subtitles. Needs no connection: the position is kept on the device and sent
 * to the server later (download/Offline.kt).
 */
@OptIn(UnstableApi::class)
class OfflinePlayerActivity : ComponentActivity(), VideoScreen {
    override val videoPlayer: Player? get() = player

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    private val app get() = application as LisekApp
    private lateinit var ui: PlayerUi
    private var player: ExoPlayer? = null
    private var saver: Job? = null
    private var itemId = ""
    private var serverId = ""
    private var ended = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.audio.pause()
        app.book.pause()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        ui = PlayerUi(this, app).also { it.audioFromPlayer = true }

        itemId = intent.getStringExtra(EXTRA_ITEM_ID).orEmpty()
        serverId = intent.getStringExtra(EXTRA_SERVER_ID).orEmpty()
        val store = app.offline.store
        val download = store.get(itemId, serverId)?.takeIf { it.status == DownloadStatus.Done }
        val video = download?.let { store.video(it) }
        if (download == null || video == null || !video.exists()) return fail()
        ui.title = download.seriesTitle?.takeIf { it.isNotBlank() } ?: download.title
        ui.subtitle = if (download.season != null && download.episode != null) {
            listOf(getString(R.string.episode_short, download.season, download.episode), download.title).filter { it.isNotBlank() }.joinToString(" · ")
        } else {
            null
        }

        val subtitles = download.subtitles.mapNotNull { sub ->
            val file = store.subtitle(download, sub.file).takeIf { it.exists() } ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(sub.language)
                .setLabel(sub.label ?: sub.language)
                .setSelectionFlags(
                    (if (sub.isDefault) C.SELECTION_FLAG_DEFAULT else 0) or (if (sub.forced) C.SELECTION_FLAG_FORCED else 0),
                )
                .build()
        }
        val item = MediaItem.Builder()
            .setUri(Uri.fromFile(video))
            .setMediaId(download.itemId)
            .setSubtitleConfigurations(subtitles)
            .build()
        val subtitleLanguage = app.playback.value.value.subtitleLanguage
        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages(*PlaybackPrefs.AUDIO_LANGUAGES.toTypedArray())
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitleLanguage == "")
            .setPreferredTextLanguages(*listOfNotNull(subtitleLanguage?.takeIf { it.isNotEmpty() }).toTypedArray())
            .build()
        exo.addListener(listener)
        player = exo
        ui.attach(exo)
        val startOver = intent.getBooleanExtra(EXTRA_START_OVER, false)
        val start = if (startOver || download.watched) 0L else (download.positionSeconds * 1000).toLong().coerceAtLeast(0)
        exo.setMediaItem(item, start)
        exo.prepare()
        exo.playWhenReady = true
        saver = lifecycleScope.launch {
            while (isActive) {
                delay(SAVE_EVERY_MS)
                if (player?.isPlaying == true) save()
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) save()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                ended = true
                save()
                finish()
            }
        }

        override fun onPlayerError(error: PlaybackException) = fail()
    }

    /** Keeps the position on the device (and marks it to be sent to the server). */
    private fun save() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE) return
        val position = p.currentPosition / 1000.0
        if (!ended && position < 1.0) return
        val duration = p.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0)
        app.offline.savePosition(itemId, serverId, position, duration, ended)
    }

    private fun fail() {
        if (isFinishing) return
        Toast.makeText(this, R.string.offline_play_failed, Toast.LENGTH_LONG).show()
        finish()
    }

    // See PlayerActivity: the platform method is public; lint mistakes it for restricted API.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = ui.onKey(event) || super.dispatchKeyEvent(event)

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        ui.inPictureInPicture = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            player?.isPlaying == true
        ) {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    override fun onStop() {
        super.onStop()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode) player?.pause()
        if (isFinishing) release()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        val p = player ?: return
        save()
        saver?.cancel()
        ui.detach()
        p.removeListener(listener)
        p.release()
        player = null
        // Back online already: send the position now.
        app.offline.syncSoon()
    }

    companion object {
        private const val EXTRA_ITEM_ID = "item_id"
        private const val EXTRA_SERVER_ID = "server_id"
        private const val EXTRA_START_OVER = "start_over"
        private const val SAVE_EVERY_MS = 10_000L

        fun intent(context: Context, itemId: String, serverId: String, startOver: Boolean = false): Intent =
            Intent(context, OfflinePlayerActivity::class.java)
                .putExtra(EXTRA_ITEM_ID, itemId)
                .putExtra(EXTRA_SERVER_ID, serverId)
                .putExtra(EXTRA_START_OVER, startOver)
    }
}
