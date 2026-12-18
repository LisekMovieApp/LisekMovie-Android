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
import androidx.media3.exoplayer.analytics.AnalyticsListener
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
import com.lisekmovie.android.data.isTemporary
import com.lisekmovie.android.ui.errorMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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

    /** The quality the viewer picked; [quality] may be lower after stalls. */
    private var chosenQuality = Quality.Original

    /** The viewer picked a quality here: no automatic changes. */
    private var qualityLocked = false

    /** The last session and where it was, to start again after the stream broke. */
    private var lastSession: StartResponse? = null
    private var lastPosition = 0L
    private var reconnect: Job? = null

    /** Stalls: when recent ones began, the one going on, and when buffering is expected. */
    private val stalls = ArrayDeque<Long>()
    private var stallSince: Long? = null
    private var settledFrom = 0L
    private var stallWatch: Job? = null

    /** For the statistics. */
    private var droppedFrames = 0
    private var decoderName: String? = null
    private var bandwidth = 0L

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
        chosenQuality = quality
        ui = PlayerUi(this, app).also {
            it.quality = quality
            it.onQuality = ::changeQuality
            it.onStats = ::statsLines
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
                fail(e)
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

    // ---- getting a broken stream back ----------------------------------------------

    /** The stream broke (network, WireGuard, server restart): start again where it stopped. */
    private fun beginReconnect() {
        if (reconnect?.isActive == true || isFinishing) return
        val old = session ?: lastSession ?: return fail()
        val at = lastPosition / 1000.0
        heartbeat?.cancel()
        stopUnplayed(old.copy(positionSeconds = at))
        session = null
        stallSince = null
        stalls.clear()
        player?.stop()
        reconnect = lifecycleScope.launch {
            for (attempt in 1..RECONNECT_ATTEMPTS) {
                ui.reconnecting = getString(R.string.player_reconnecting) to
                    getString(R.string.player_reconnect_attempt, attempt, RECONNECT_ATTEMPTS)
                val wait = RECONNECT_DELAYS[minOf(attempt - 1, RECONNECT_DELAYS.size - 1)] * 1000L
                // Sooner when the network comes back.
                kotlinx.coroutines.withTimeoutOrNull(wait) {
                    com.lisekmovie.android.data.NetworkState.back.first()
                }
                val response = try {
                    app.api.startPlayback(old.itemId, startRequest(startAt = at, startOver = false))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e.isTemporary()) continue
                    ui.reconnecting = null
                    return@launch fail(e)
                }
                ui.reconnecting = null
                session = response
                showSession(response)
                play(response)
                ui.showNotice(getString(R.string.player_reconnected))
                return@launch
            }
            ui.reconnecting = null
            fail()
        }
    }

    private fun startRequest(startAt: Double?, startOver: Boolean) = StartRequest(
        client = Capabilities.detect(this),
        startPositionSeconds = startAt ?: if (startOver) 0.0 else null,
        audioStreamIndex = audioIndex,
        maxHeight = quality.maxHeight,
        maxBitrateKbps = quality.maxBitrateKbps,
        subtitle = subtitlePick?.takeIf { it.isNotEmpty() },
    )

    /** Notes stalls and acts on them once a second while a session plays. */
    private fun watchStalls() {
        stallWatch?.cancel()
        stallWatch = lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                val p = player ?: continue
                if (p.playbackState != Player.STATE_ENDED && p.currentPosition > 0) lastPosition = p.currentPosition
                val since = stallSince ?: continue
                val stalled = System.currentTimeMillis() - since
                if (stalled >= DEAD_STALL_MS) {
                    beginReconnect()
                    continue
                }
                if (stalls.size >= STALLS_TO_LOWER || stalled >= LONG_STALL_MS) lowerQuality()
            }
        }
    }

    private fun onBuffering(buffering: Boolean) {
        val p = player ?: return
        val now = System.currentTimeMillis()
        if (!buffering || !p.playWhenReady || session == null) {
            stallSince = null
            return
        }
        if (stallSince != null || now - settledFrom < SETTLE_MS) return
        stallSince = now
        while (stalls.isNotEmpty() && now - stalls.first() > STALL_WINDOW_MS) stalls.removeFirst()
        stalls.addLast(now)
    }

    /** One step down after stalls, unless the viewer picked the quality here. */
    private fun lowerQuality() {
        if (qualityLocked || session == null) return
        val offered = Quality.offered(session?.sourceHeight)
        val lower = offered.dropWhile { it != quality }.drop(1).firstOrNull() ?: return
        if ((lower.maxHeight ?: Int.MAX_VALUE) < Quality.P480.maxHeight!!) return
        quality = lower
        ui.quality = lower
        ui.showNotice(getString(R.string.player_quality_lowered, lower.id))
        restart()
    }

    private fun statsLines(): List<Pair<String, String>> {
        val lines = mutableListOf<Pair<String, String>>()
        session?.let { s ->
            val mode = getString(
                when (s.mode) {
                    "direct_play" -> R.string.stats_direct
                    "remux" -> R.string.stats_remux
                    else -> R.string.stats_transcode
                },
            )
            lines += getString(R.string.stats_mode) to (if (s.reasons.isEmpty()) mode else "$mode (${s.reasons.joinToString()})")
            s.delivered?.let { d ->
                var sent = "${d.videoCodec} ${d.width}×${d.height}"
                if (d.toneMapped) sent += " · HDR→SDR"
                d.audioCodec?.let { sent += " · $it" + (d.audioChannels?.let { ch -> " $ch ch" } ?: "") }
                lines += getString(R.string.stats_sent) to sent
            }
        }
        val label = if (quality == Quality.Original) getString(R.string.quality_original) else quality.id
        lines += getString(R.string.stream_quality) to
            (if (quality != chosenQuality) "$label (${getString(R.string.stats_lowered)})" else label)
        val p = player ?: return lines
        p.videoFormat?.let { f ->
            var video = listOfNotNull(f.codecs ?: f.sampleMimeType, "${f.width}×${f.height}").joinToString(" ")
            if (f.frameRate > 0) video += " @ %.2f fps".format(f.frameRate)
            val transfer = f.colorInfo?.colorTransfer
            if (transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG) video += " · HDR"
            lines += getString(R.string.stats_video) to video
            if (f.bitrate > 0) lines += getString(R.string.stats_bitrate) to "%.1f Mb/s".format(f.bitrate / 1e6)
        }
        decoderName?.let { lines += getString(R.string.stats_decoder) to it }
        p.audioFormat?.let { f ->
            lines += getString(R.string.stats_audio) to listOfNotNull(f.codecs ?: f.sampleMimeType, "${f.channelCount} ch").joinToString(" ")
        }
        val buffer = "%.1f s".format(p.totalBufferedDuration / 1000.0) +
            if (bandwidth > 0) " · %.1f Mb/s".format(bandwidth / 1e6) else ""
        lines += getString(R.string.stats_buffer) to buffer
        lines += getString(R.string.stats_dropped) to droppedFrames.toString()
        lines += getString(R.string.stats_stalls) to stalls.size.toString()
        return lines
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
                created.addAnalyticsListener(analytics)
            }
        if (resetTracks) {
            applyPlaybackPrefs(exo, response)
            resetTracks = false
        }
        exo.setMediaItem(item, (response.positionSeconds * 1000).toLong().coerceAtLeast(0))
        exo.prepare()
        exo.playWhenReady = true
        lastSession = response
        lastPosition = (response.positionSeconds * 1000).toLong()
        settledFrom = System.currentTimeMillis()
        stallSince = null
        startHeartbeat()
        watchStalls()
    }

    private val analytics = object : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            this@PlayerActivity.droppedFrames += droppedFrames
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            this@PlayerActivity.decoderName = decoderName
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            bandwidth = bitrateEstimate
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = player ?: return
            if (p.playbackState == Player.STATE_READY) report(if (isPlaying) "play" else "pause")
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                settledFrom = System.currentTimeMillis()
                stallSince = null
                lastPosition = new.positionMs
                report("seek")
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            onBuffering(state == Player.STATE_BUFFERING)
            if (state == Player.STATE_ENDED) onEnded()
        }

        // A stream from the server that breaks is brought back, not given up.
        override fun onPlayerError(error: PlaybackException) {
            if (session != null || lastSession != null) beginReconnect() else fail()
        }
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
        // Ended long before the end: the connection broke, the film did not end.
        val length = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: ((ended.durationSeconds ?: 0.0) * 1000).toLong()
        if (length > 0 && lastPosition + EARLY_END_MS < length) return beginReconnect()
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
        chosenQuality = chosen
        qualityLocked = true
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

    private fun fail(error: Throwable? = null) {
        if (isFinishing) return
        // A reason the viewer can act on (no network, WireGuard, busy server) beats "could not play".
        val text = error?.let { errorMessage(it) }?.takeIf { it != R.string.error_generic } ?: R.string.player_failed
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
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
        stallWatch?.cancel()
        reconnect?.cancel()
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

        /** Waits between attempts to get a broken stream back (seconds); about 5 minutes in all. */
        private val RECONNECT_DELAYS = longArrayOf(1, 2, 4, 8, 15, 30)
        private const val RECONNECT_ATTEMPTS = 14

        /** Stalls this close together lower the quality; so does one long stall. */
        private const val STALLS_TO_LOWER = 3
        private const val STALL_WINDOW_MS = 120_000L
        private const val LONG_STALL_MS = 8_000L

        /** Buffering this long counts as a lost connection. */
        private const val DEAD_STALL_MS = 30_000L

        /** Buffering just after a start or seek is expected. */
        private const val SETTLE_MS = 4_000L

        /** An end this far before the real end is a broken connection. */
        private const val EARLY_END_MS = 30_000L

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
