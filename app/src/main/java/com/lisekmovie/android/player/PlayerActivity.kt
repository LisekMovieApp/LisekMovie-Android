package com.lisekmovie.android.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.net.toUri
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
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.NextEpisode
import com.lisekmovie.android.data.PlaybackPrefs
import com.lisekmovie.android.data.PlaybackProgress
import com.lisekmovie.android.data.StartRequest
import com.lisekmovie.android.data.StartResponse
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Countdown before the next episode starts by itself. */
internal const val NEXT_UP_SECONDS = 10

/**
 * Full-screen video player (Media3 ExoPlayer with the controls of [PlayerUi]).
 *
 * Flow (LisekMovie-Desktop docs/SERVER_API.md §6): start a playback session
 * with this device's decoders, play `stream_url` (direct file with Range, or
 * HLS when the server transcodes), report `play`/`pause`/`seek`, heartbeat
 * on the server's interval, and a final `stop` or `ended` when leaving.
 * The stream URL carries an item-scoped `?ticket=`, so no session token is
 * given to the player.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    /** Language the screen was built in; another one (changed account) rebuilds it. */
    private var builtLanguage = ""

    private fun followLanguage() {
        builtLanguage = AppLanguage.current(this)
        lifecycleScope.launch {
            (application as LisekApp).languageChanges.collect {
                if (AppLanguage.current(this@PlayerActivity) != builtLanguage) recreate()
            }
        }
    }
    private val app get() = application as LisekApp
    private lateinit var ui: PlayerUi
    private var player: ExoPlayer? = null
    private var session: StartResponse? = null
    private var heartbeat: Job? = null
    private var heartbeatSeconds = DEFAULT_HEARTBEAT
    private var finished = false

    /** Audio stream picked in this screen; null: the server's choice. */
    private var audioIndex: Int? = null
    private var quality = Quality.Original
    private var next: NextEpisode? = null

    /** The item whose title and next episode the controls show. */
    private var shownItem: String? = null
    private var countdown: Job? = null

    /** A new video: apply the subtitle settings (a restart for audio or quality keeps the viewer's pick). */
    private var resetTracks = true

    /** Subtitles picked on the details page: a track id, "" for none; null follows the settings. */
    private var subtitlePick: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A video takes over from the music player (desktop does the same).
        app.audio.pause()
        app.book.pause()
        followLanguage()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        quality = Quality.saved(this)
        ui = PlayerUi(this, app).also {
            it.quality = quality
            it.onQuality = ::changeQuality
            it.onNextDismiss = ::dismissNext
            it.onActivity = { autoAdvances = 0 }
        }

        val itemId = intent.getStringExtra(EXTRA_ITEM_ID) ?: return finish()
        if (intent.hasExtra(EXTRA_AUDIO)) audioIndex = intent.getIntExtra(EXTRA_AUDIO, 0)
        subtitlePick = intent.getStringExtra(EXTRA_SUBTITLE)
        val startAt = if (intent.hasExtra(EXTRA_START_AT)) intent.getDoubleExtra(EXTRA_START_AT, 0.0) else null
        start(itemId, startOver = intent.getBooleanExtra(EXTRA_START_OVER, false), startAt = startAt)
    }

    private fun start(itemId: String, startOver: Boolean, startAt: Double? = null) {
        lifecycleScope.launch {
            val response = try {
                app.api.startPlayback(
                    itemId,
                    StartRequest(
                        client = Capabilities.detect(this@PlayerActivity),
                        startPositionSeconds = startAt ?: if (startOver) 0.0 else null,
                        audioStreamIndex = audioIndex,
                        maxHeight = quality.maxHeight,
                        maxBitrateKbps = quality.maxBitrateKbps,
                        subtitle = subtitlePick?.takeIf { it.isNotEmpty() },
                    ),
                )
            } catch (e: Exception) {
                fail()
                return@launch
            }
            // No stream picked yet: ask again for the first preferred audio language the file has.
            if (audioIndex == null) {
                val wanted = PlaybackPrefs.pickAudio(response.audioTracks, response.selectedAudioStreamIndex)
                if (wanted != null) {
                    audioIndex = wanted
                    stopUnplayed(response)
                    start(itemId, startOver, startAt ?: response.positionSeconds)
                    return@launch
                }
            }
            session = response
            showSession(response)
            play(response)
        }
    }

    /** Fills the controls for a started session; the episode line and the next episode come after it. */
    private fun showSession(response: StartResponse) {
        ui.knownDuration = ((response.durationSeconds ?: 0.0) * 1000).toLong()
        ui.qualities = Quality.offered(response.sourceHeight)
        ui.quality = quality
        val current = audioIndex ?: response.selectedAudioStreamIndex ?: response.audioTracks.firstOrNull { it.isDefault }?.index
        ui.audio = response.audioTracks.map { track ->
            TrackOption(
                trackName(this, track.language, track.title, forced = false),
                audioDetail(track.codec, track.channels),
                track.index == current,
            ) { changeAudio(track.index, current) }
        }
        ui.trickplay.load(response.itemId)
        if (shownItem == response.itemId) return
        shownItem = response.itemId
        ui.title = response.title
        ui.subtitle = null
        ui.onNext = null
        next = null
        lifecycleScope.launch {
            val item = runCatching { app.api.mediaItem(response.itemId) }.getOrNull() ?: return@launch
            if (shownItem != response.itemId) return@launch
            if (item.title.isNotBlank()) ui.title = item.title
            ui.subtitle = episodeLabel(item.season, item.episode) ?: item.year?.toString()
            if (item.episode == null) return@launch
            val following = runCatching { app.api.nextEpisode(response.itemId) }.getOrNull() ?: return@launch
            if (shownItem != response.itemId) return@launch
            next = following
            ui.onNext = { playNext(following) }
        }
    }

    private fun episodeLabel(season: Int?, episode: Int?): String? =
        if (season != null && episode != null) getString(R.string.episode_short, season, episode) else null

    private fun play(response: StartResponse) {
        val url = app.api.absolute(response.streamUrl) ?: return fail()
        val subtitles = response.subtitleTracks
            .filter { it.external && !it.url.isNullOrBlank() }
            .mapNotNull { track ->
                val subUrl = app.api.absolute(track.url!!) ?: return@mapNotNull null
                MediaItem.SubtitleConfiguration.Builder(subUrl.toUri())
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(track.language)
                    .setLabel(track.title ?: track.language)
                    .setSelectionFlags(
                        (if (track.id == response.selectedSubtitle) C.SELECTION_FLAG_DEFAULT else 0) or
                            (if (track.forced) C.SELECTION_FLAG_FORCED else 0),
                    )
                    .build()
            }
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaId(response.itemId)
            .apply { if (response.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(subtitles)
            .build()

        val exo = player ?: ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(app.http)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
            .also { created ->
                player = created
                ui.attach(created)
                created.addListener(listener)
            }
        if (resetTracks) {
            applyPlaybackPrefs(exo, response)
            resetTracks = false
        }
        exo.setMediaItem(item, (response.positionSeconds * 1000).toLong().coerceAtLeast(0))
        exo.prepare()
        exo.playWhenReady = true
        startHeartbeat()
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = player ?: return
            if (p.playbackState == Player.STATE_READY) report(if (isPlaying) "play" else "pause")
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) report("seek")
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) onEnded()
        }

        override fun onPlayerError(error: PlaybackException) = fail()
    }

    /** Ends a server session that never played (replaced before the first frame), keeping its position. */
    private fun stopUnplayed(s: StartResponse) {
        val progress = PlaybackProgress(
            sessionId = s.sessionId,
            positionSeconds = s.positionSeconds,
            durationSeconds = s.durationSeconds ?: 0.0,
            paused = true,
            event = "stop",
        )
        app.appScope.launch { runCatching { app.api.reportProgress(progress) } }
    }

    /** Audio and subtitle choice of a new video; kept across restarts. */
    private fun applyPlaybackPrefs(exo: ExoPlayer, response: StartResponse) {
        val pick = subtitlePick
        // A pick on the details page wins over the remembered one: its track is the server's
        // selected one (flagged default), so only the default track is taken.
        val picked = pick?.takeIf { it.isNotEmpty() }?.let { id -> response.subtitleTracks.firstOrNull { it.id == id } }
        val language = if (pick != null) picked?.language.orEmpty() else app.playback.value.value.subtitleLanguage
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, if (picked != null) false else language == "")
            // None: the file's default track.
            .setPreferredTextLanguages(*listOfNotNull(language?.takeIf { it.isNotEmpty() }).toTypedArray())
            .setPreferredAudioLanguages(*PlaybackPrefs.AUDIO_LANGUAGES.toTypedArray())
            .build()
    }

    /** Sends one progress report; the answer sets the heartbeat interval. */
    private fun report(event: String, onDone: (() -> Unit)? = null) {
        val s = session ?: return
        val p = player ?: return
        val progress = PlaybackProgress(
            sessionId = s.sessionId,
            positionSeconds = p.currentPosition / 1000.0,
            durationSeconds = p.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0) ?: (s.durationSeconds ?: 0.0),
            paused = !p.isPlaying,
            event = event,
        )
        // Final reports run in the app scope so they finish after the screen closes.
        app.appScope.launch {
            runCatching { app.api.reportProgress(progress) }.onSuccess { ack ->
                heartbeatSeconds = when (ack.nextReportSeconds) {
                    0 -> DEFAULT_HEARTBEAT
                    else -> ack.nextReportSeconds.coerceIn(5, 60)
                }
            }
            onDone?.let { lifecycleScope.launch { it() } }
        }
    }

    private fun startHeartbeat() {
        heartbeat?.cancel()
        heartbeat = lifecycleScope.launch {
            while (isActive) {
                delay(heartbeatSeconds * 1000L)
                if (player?.isPlaying == true) report("heartbeat")
            }
        }
    }

    /** End of the video: report `ended`, then offer the next episode when there is one. */
    private fun onEnded() {
        val ended = session ?: return
        report("ended")
        session = null
        heartbeat?.cancel()
        lifecycleScope.launch {
            val following = next ?: runCatching { app.api.nextEpisode(ended.itemId) }.getOrNull()
            if (following == null || isFinishing) return@launch finish()
            countDownTo(following)
        }
    }

    /**
     * Web "Next episode" card: plays the next episode after 10 s unless dismissed. After
     * three episodes in a row that nobody touched, it waits for Play.
     */
    private fun countDownTo(following: NextEpisode) {
        countdown?.cancel()
        ui.onNext = { playNext(following) }
        val card = NextCard(
            episodeLabel(following.season, following.episode),
            following.title,
            app.api.absolute(following.backdropUrl),
            secondsLeft = null,
        )
        ui.nextCard = card
        if (autoAdvances >= AUTO_ADVANCE_LIMIT) return
        countdown = lifecycleScope.launch {
            for (left in NEXT_UP_SECONDS downTo 1) {
                ui.nextCard = card.copy(secondsLeft = left)
                delay(1000)
            }
            autoAdvances++
            playNext(following)
        }
    }

    private fun playNext(following: NextEpisode) {
        countdown?.cancel()
        ui.nextCard = null
        heartbeat?.cancel()
        // Skipped before its end: the server keeps the place.
        if (session != null) report("stop")
        session = null
        player?.stop()
        audioIndex = null
        subtitlePick = null
        resetTracks = true
        start(following.id, startOver = false)
    }

    private fun dismissNext() {
        countdown?.cancel()
        ui.nextCard = null
        ui.show()
    }

    private fun changeAudio(index: Int, current: Int?) {
        if (index == current) return
        audioIndex = index
        restart()
    }

    private fun changeQuality(chosen: Quality) {
        if (chosen == quality) return
        quality = chosen
        ui.quality = chosen
        Quality.save(this, chosen)
        restart()
    }

    /** A new server session at the same position (another audio stream or quality). */
    private fun restart() {
        val s = session ?: return
        val position = (player?.currentPosition ?: 0L) / 1000.0
        heartbeat?.cancel()
        report("stop")
        session = null
        start(s.itemId, startOver = false, startAt = position)
    }

    private fun fail() {
        if (isFinishing) return
        Toast.makeText(this, R.string.player_failed, Toast.LENGTH_LONG).show()
        finish()
    }

    // Activity.dispatchKeyEvent is public platform API; androidx.core's ComponentActivity
    // marks its own override @RestrictTo, which makes lint report a false RestrictedApi error.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = ui.onKey(event) || super.dispatchKeyEvent(event)

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        ui.inPictureInPicture = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Phones: keep the video in a small window when the user goes home.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            !Capabilities.isTv(this) && player?.isPlaying == true
        ) {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    override fun onStop() {
        super.onStop()
        // Leaving the screen (not PiP): pause and save the position.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode) player?.pause()
        if (isFinishing) release()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        if (finished) return
        finished = true
        // A download of this video starts offline play from the place reached here.
        app.appScope.launch {
            delay(3000)
            app.offline.sync()
        }
        heartbeat?.cancel()
        // Final `stop` ends the server session (and stops an HLS transcode).
        if (session != null) report("stop")
        session = null
        ui.detach()
        player?.removeListener(listener)
        player?.release()
        player = null
    }

    companion object {
        private const val EXTRA_ITEM_ID = "item_id"
        private const val EXTRA_START_OVER = "start_over"
        private const val DEFAULT_HEARTBEAT = 15

        /** Episodes in a row the countdown may start with nobody touching anything. */
        private const val AUTO_ADVANCE_LIMIT = 3
        private var autoAdvances = 0

        private const val EXTRA_START_AT = "start_at"
        private const val EXTRA_AUDIO = "audio"
        private const val EXTRA_SUBTITLE = "subtitle"

        /** [audio] and [subtitle] come from the details page's picker ("" = subtitles off). */
        fun intent(
            context: Context,
            itemId: String,
            startOver: Boolean,
            startAt: Double? = null,
            audio: Int? = null,
            subtitle: String? = null,
        ): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_ITEM_ID, itemId)
                .putExtra(EXTRA_START_OVER, startOver)
                .apply {
                    if (startAt != null) putExtra(EXTRA_START_AT, startAt)
                    if (audio != null) putExtra(EXTRA_AUDIO, audio)
                    if (subtitle != null) putExtra(EXTRA_SUBTITLE, subtitle)
                }
    }
}
