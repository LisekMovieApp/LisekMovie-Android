package com.lisekmovie.android.player

import com.lisekmovie.android.data.AppLanguage
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.ImageButton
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
import android.graphics.Color
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.PlaybackPrefs
import com.lisekmovie.android.data.PlaybackProgress
import com.lisekmovie.android.data.SubtitleMode
import com.lisekmovie.android.data.StartRequest
import com.lisekmovie.android.data.StartResponse
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-screen video player (Media3 ExoPlayer + PlayerView).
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
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null
    private var session: StartResponse? = null
    private var heartbeat: Job? = null
    private var heartbeatSeconds = DEFAULT_HEARTBEAT
    private var finished = false

    /** Audio stream picked in this screen; null: the server's choice. */
    private var audioIndex: Int? = null
    private var quality = Quality.Original
    private lateinit var audioButton: ImageButton
    private lateinit var qualityButton: ImageButton
    private lateinit var nextUp: NextUpCard
    private var countdown: Job? = null

    /** A new video: apply the subtitle settings (a restart for audio or quality keeps the viewer's pick). */
    private var resetTracks = true

    /** Subtitles picked on the details page: a track id, "" for none; null follows the settings. */
    private var subtitlePick: String? = null
    private lateinit var trickplay: TrickplayPreview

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
        playerView = PlayerView(this).apply {
            keepScreenOn = true
            setShowNextButton(false)
            setShowPreviousButton(false)
            setShowSubtitleButton(true)
        }
        quality = Quality.saved(this)
        nextUp = NextUpCard(this)
        val root = FrameLayout(this).apply {
            addView(playerView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(nextUp.view, nextUp.layoutParams())
        }
        setContentView(root)
        trickplay = TrickplayPreview(app, root, lifecycleScope)
        addControllerButtons()
        addScrubPreview()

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
                val wanted = app.playback.value.value.pickAudio(response.audioTracks, response.selectedAudioStreamIndex)
                if (wanted != null) {
                    audioIndex = wanted
                    stopUnplayed(response)
                    start(itemId, startOver, startAt ?: response.positionSeconds)
                    return@launch
                }
            }
            session = response
            audioButton.visibility = if (response.audioTracks.size > 1) View.VISIBLE else View.GONE
            qualityButton.visibility = if (Quality.offered(response.sourceHeight).size > 1) View.VISIBLE else View.GONE
            trickplay.load(response.itemId)
            play(response)
        }
    }

    /** Thumbnails over the time bar while dragging it (touch) or seeking with the remote. */
    private fun addScrubPreview() {
        val bar = playerView.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress) ?: return
        bar.addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) = preview(position, bar)
            override fun onScrubMove(timeBar: TimeBar, position: Long) = preview(position, bar)
            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) = trickplay.hide()
        })
    }

    private fun preview(positionMs: Long, bar: View, flash: Boolean = false) {
        val duration = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val fraction = positionMs.toFloat() / duration
        if (flash) trickplay.flash(positionMs / 1000.0, fraction, bar) else trickplay.show(positionMs / 1000.0, fraction, bar)
    }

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
                playerView.player = created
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

    /** Subtitle choice and look from the settings; set for each new video, kept across restarts. */
    private fun applyPlaybackPrefs(exo: ExoPlayer, response: StartResponse) {
        val prefs = app.playback.value.value
        val pick = subtitlePick
        // A pick on the details page wins over the settings: its track is the server's
        // selected one (flagged default), so only the default track is taken.
        val picked = pick?.takeIf { it.isNotEmpty() }?.let { id -> response.subtitleTracks.firstOrNull { it.id == id } }
        val languages = when {
            picked != null -> listOfNotNull(picked.language).toTypedArray()
            prefs.subtitleMode == SubtitleMode.Always -> PlaybackPrefs.languageList(prefs.subtitleLanguages).toTypedArray()
            else -> emptyArray()
        }
        val ignored = when {
            pick != null -> 0
            else -> when (prefs.subtitleMode) {
                SubtitleMode.Auto, SubtitleMode.Always -> 0
                SubtitleMode.ForcedOnly -> C.SELECTION_FLAG_DEFAULT
                SubtitleMode.Off -> C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED
            }
        }
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, pick == "")
            // Auto follows the file's default track; Always takes any track in a preferred language.
            .setPreferredTextLanguages(*languages)
            .setPreferredAudioLanguages(*PlaybackPrefs.languageList(prefs.audioLanguages).toTypedArray())
            .setIgnoredTextSelectionFlags(ignored)
            .build()
        playerView.subtitleView?.apply {
            setApplyEmbeddedFontSizes(false)
            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * prefs.subtitleSize.scale)
            setStyle(
                CaptionStyleCompat(
                    Color.WHITE,
                    Color.argb(prefs.subtitleBackground * 255 / 100, 0, 0, 0),
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                    Color.BLACK,
                    null,
                ),
            )
        }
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

    /** End of the video: report `ended`, then play the next episode when there is one. */
    private fun onEnded() {
        val ended = session ?: return
        report("ended")
        session = null
        heartbeat?.cancel()
        lifecycleScope.launch {
            val next = runCatching { app.api.nextEpisode(ended.itemId) }.getOrNull()
            if (next == null || isFinishing) return@launch finish()
            countDownTo(next.id, next.title)
        }
    }

    /** Web "Następny odcinek" card: plays the next episode after 10 s unless cancelled. */
    private fun countDownTo(nextId: String, title: String?) {
        countdown?.cancel()
        val playNext = {
            countdown?.cancel()
            nextUp.hide()
            audioIndex = null
            subtitlePick = null
            resetTracks = true
            start(nextId, startOver = false)
        }
        nextUp.show(title, onPlay = playNext, onCancel = {
            countdown?.cancel()
            nextUp.hide()
            playerView.showController()
        })
        // Autoplay off (settings): the card waits for Play, as on desktop.
        if (!app.playback.value.value.autoplayNext) {
            nextUp.setSecondsLeft(null)
            return
        }
        countdown = lifecycleScope.launch {
            for (left in NEXT_UP_SECONDS downTo 1) {
                nextUp.setSecondsLeft(left)
                delay(1000)
            }
            playNext()
        }
    }

    /** Audio and quality buttons next to the player's own subtitle and settings buttons. */
    private fun addControllerButtons() {
        val bar = playerView.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_basic_controls)
        val settings = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_settings)
        fun button(icon: Int, label: Int, onClick: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = getString(label)
            settings?.let {
                background = it.background?.constantState?.newDrawable()
                setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom)
                layoutParams = ViewGroup.LayoutParams(it.layoutParams)
            }
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onClick() }
        }
        audioButton = button(R.drawable.ic_volume, R.string.audio_track) { chooseAudio() }
        qualityButton = button(R.drawable.ic_tune, R.string.stream_quality) { chooseQuality() }
        if (bar != null) {
            val at = settings?.let { bar.indexOfChild(it) }?.takeIf { it >= 0 } ?: 0
            bar.addView(qualityButton, at)
            bar.addView(audioButton, at)
        }
    }

    private fun chooseAudio() {
        val s = session ?: return
        val tracks = s.audioTracks
        val current = audioIndex ?: s.selectedAudioStreamIndex ?: tracks.firstOrNull { it.isDefault }?.index
        pick(R.string.audio_track, tracks.map { it.label(this) }, tracks.indexOfFirst { it.index == current }) { which ->
            val chosen = tracks[which].index
            if (chosen != current) {
                audioIndex = chosen
                restart()
            }
        }
    }

    private fun chooseQuality() {
        val offered = Quality.offered(session?.sourceHeight)
        pick(R.string.stream_quality, offered.map { it.label(this) }, offered.indexOf(quality)) { which ->
            val chosen = offered[which]
            if (chosen != quality) {
                quality = chosen
                Quality.save(this, chosen)
                restart()
            }
        }
    }

    private fun pick(title: Int, labels: List<String>, checked: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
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
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // The next-episode card keeps the remote while it is shown.
        if (nextUp.isShown) return super.dispatchKeyEvent(event)
        if (seekKey(event)) return true
        // D-pad and remote keys go to the player controls first (show controls, seek, play/pause).
        if (event.keyCode != KeyEvent.KEYCODE_BACK && playerView.dispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /**
     * Left/Right on the remote seek 10 s back or forward, as on the web panel, while the
     * controls are hidden or the play button or time bar has the focus. With the focus
     * anywhere else in the bar (subtitles, settings) they move the focus as usual.
     */
    private fun seekKey(event: KeyEvent): Boolean {
        val back = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
        if (!back && event.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false
        val p = player ?: return false
        val focusedId = playerView.findFocus()?.id
        val seeks = !playerView.isControllerFullyVisible ||
            focusedId == androidx.media3.ui.R.id.exo_play_pause ||
            focusedId == androidx.media3.ui.R.id.exo_progress
        if (!seeks) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (back) p.seekBack() else p.seekForward()
            playerView.showController()
            // After the next layout: the bar has no place on screen while the controls were hidden.
            playerView.findViewById<View>(androidx.media3.ui.R.id.exo_progress)?.let { bar ->
                bar.post { preview(p.currentPosition, bar, flash = true) }
            }
        }
        return true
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
        player?.removeListener(listener)
        player?.release()
        player = null
        if (::trickplay.isInitialized) trickplay.clear()
    }

    companion object {
        private const val EXTRA_ITEM_ID = "item_id"
        private const val EXTRA_START_OVER = "start_over"
        private const val DEFAULT_HEARTBEAT = 15
        private const val NEXT_UP_SECONDS = 10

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
