package com.lisekmovie.android.player

import android.content.Context
import android.graphics.Color
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.ui.theme.LisekTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The side panel over the video: audio and subtitles, or the playback settings. */
enum class PlayerMenu { Tracks, Settings }

/** One line of the audio or subtitle list: the name, and codec and channels under it. */
data class TrackOption(val name: String, val detail: String?, val selected: Boolean, val pick: () -> Unit)

/** "Next episode" at the end of an episode; [secondsLeft] null: it waits for Play. */
data class NextCard(val label: String?, val title: String?, val imageUrl: String?, val secondsLeft: Int?)

/** The room this player is in; [members] null: not connected. [onCopy] copies its link. */
data class RoomBadge(val label: String, val members: List<String>?, val failed: Boolean, val onCopy: (() -> Unit)?)

/**
 * The video screen of this app: the picture and subtitles of Media3's PlayerView with
 * the web player's controls drawn over them ([PlayerControls]). It holds what the
 * controls show and turns keys, taps and the seek bar into player commands.
 */
@OptIn(UnstableApi::class)
class PlayerUi(private val activity: ComponentActivity, val app: LisekApp) {
    val isTv = Capabilities.isTv(activity)
    private val scope = activity.lifecycleScope

    val playerView = PlayerView(activity).apply {
        keepScreenOn = true
        useController = false
        isFocusable = false
        descendantFocusability = FrameLayout.FOCUS_BLOCK_DESCENDANTS
    }
    val trickplay = Trickplay(app, scope)

    var title by mutableStateOf("")
    var subtitle by mutableStateOf<String?>(null)
    var visible by mutableStateOf(true)
        private set
    var menu by mutableStateOf<PlayerMenu?>(null)
        private set
    var inPictureInPicture by mutableStateOf(false)

    /** Bumped by every key and tap: the controls stay while they are used. */
    var touched by mutableIntStateOf(0)
        private set

    /** The controls came up for a seek: the seek bar takes the focus, not Play. */
    var focusSeekbar by mutableStateOf(false)
        private set

    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(true)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var buffered by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var speed by mutableStateOf(1f)
        private set

    /** Length from the server until the player knows it. */
    var knownDuration = 0L

    /** Where the viewer is seeking to; the player jumps there after a short pause. */
    var pending by mutableStateOf<Long?>(null)
        private set
    var dragging by mutableStateOf(false)
        private set

    /** Seconds jumped by double taps or keys, shown for a moment; its id restarts the fade. */
    var jump by mutableIntStateOf(0)
        private set
    private var jumpJob: Job? = null
    private var seekJob: Job? = null

    var audio by mutableStateOf<List<TrackOption>>(emptyList())
    var subtitles by mutableStateOf<List<TrackOption>>(emptyList())
        private set
    var subtitlesOff by mutableStateOf(false)
        private set

    /** Null: the quality cannot be changed (a file on the phone). */
    var qualities by mutableStateOf<List<Quality>>(emptyList())
    var quality by mutableStateOf(Quality.Original)
    var onQuality: (Quality) -> Unit = {}

    /** Plays the next episode; null without one. */
    var onNext by mutableStateOf<(() -> Unit)?>(null)
    var nextCard by mutableStateOf<NextCard?>(null)
    var onNextDismiss: () -> Unit = {}

    /** Watching together; null: alone. */
    var room by mutableStateOf<RoomBadge?>(null)

    /** "Reconnecting…" with its attempt line while the stream is being brought back. */
    var reconnecting by mutableStateOf<Pair<String, String>?>(null)

    /** A short message over the video (quality lowered, connection back). */
    var notice by mutableStateOf<String?>(null)
    private var noticeJob: Job? = null

    /** Playback statistics: off, the one-line bar or the full panel, and what they show. */
    var statsLevel by mutableStateOf(lastStatsLevel)
        private set
    var stats by mutableStateOf<PlaybackStats?>(null)
    var onStats: () -> PlaybackStats? = { null }

    fun showNotice(text: String) {
        notice = text
        noticeJob?.cancel()
        noticeJob = scope.launch {
            delay(6_000)
            notice = null
        }
    }

    /** Info key or I: off, bar, full panel, off. */
    fun cycleStats() = showStats(StatsLevel.entries[(statsLevel.ordinal + 1) % StatsLevel.entries.size])

    /** The settings panel's switch: the full panel, shown once the settings close. */
    fun toggleStatsFromMenu() {
        showStats(if (statsLevel == StatsLevel.Off) StatsLevel.Full else StatsLevel.Off)
        if (statsLevel != StatsLevel.Off) open(null)
    }

    fun hideStats() = showStats(StatsLevel.Off)

    private fun showStats(level: StatsLevel) {
        statsLevel = level
        lastStatsLevel = level
        if (level == StatsLevel.Off) stats = null
    }

    /** Called for every sign that someone is watching. */
    var onActivity: () -> Unit = {}

    /** Audio tracks come from the file itself, not from the server (offline). */
    var audioFromPlayer = false

    private var player: Player? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
        override fun onTracksChanged(tracks: Tracks) = refreshTracks(tracks)
        override fun onCues(cueGroup: CueGroup) {
            // Subtitles that say where they stand are not moved by the view's own bottom margin:
            // ASS gives a part of the height, WebVTT a line counted from the bottom.
            placedMargin = cueGroup.cues
                .mapNotNull { placedMargin(it.line, it.lineType == Cue.LINE_TYPE_FRACTION, it.lineAnchor == Cue.ANCHOR_TYPE_END) }
                .minOrNull()
            placeSubtitles()
        }
    }

    init {
        activity.setContentView(
            FrameLayout(activity).apply {
                setBackgroundColor(Color.BLACK)
                addView(playerView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(
                    ComposeView(activity).apply {
                        setContent { LisekTheme(isTv = isTv) { PlayerControls(this@PlayerUi, onBack = activity::finish) } }
                    },
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
                )
            },
        )
        applySubtitleStyle()
    }

    fun attach(new: Player) {
        player = new
        playerView.player = new
        new.addListener(listener)
        refresh()
    }

    fun detach() {
        seekJob?.cancel()
        player?.removeListener(listener)
        playerView.player = null
        player = null
        trickplay.clear()
    }

    private fun refresh() {
        val p = player ?: return
        playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
        buffering = p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE
        refreshTimeline()
        duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: knownDuration
        speed = p.playbackParameters.speed
    }

    internal fun refreshTimeline() {
        val p = player ?: return
        position = p.currentPosition
        buffered = p.bufferedPosition
    }

    // ---- showing and hiding -------------------------------------------------------

    fun poke() {
        touched++
        onActivity()
    }

    fun show(seekbar: Boolean = false) {
        if (!visible) focusSeekbar = seekbar
        visible = true
        poke()
    }

    fun hide() {
        visible = false
        menu = null
    }

    fun open(which: PlayerMenu?) {
        menu = which
        poke()
    }

    // ---- commands -------------------------------------------------------------------

    fun togglePlay() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        p.playWhenReady = !p.playWhenReady || p.playbackState == Player.STATE_ENDED
        refresh()
        show()
    }

    /** Jumps [seconds] from where the viewer already is or is going to. Quick presses add up. */
    fun seekBy(seconds: Int) {
        val p = player ?: return
        val from = pending ?: p.currentPosition
        seekSoon(from + seconds * 1000L)
        jump += seconds
        jumpJob?.cancel()
        jumpJob = scope.launch {
            delay(800)
            jump = 0
        }
        poke()
    }

    private fun seekSoon(to: Long) {
        pending = clampSeek(to, duration)
        seekJob?.cancel()
        seekJob = scope.launch {
            delay(400)
            commitSeek()
        }
    }

    /** The finger on the seek bar, [fraction] of its width. */
    fun drag(fraction: Float) {
        seekJob?.cancel()
        dragging = true
        pending = clampSeek((fraction.coerceIn(0f, 1f) * duration).toLong(), duration)
        poke()
    }

    fun dragEnd(commit: Boolean) {
        dragging = false
        if (commit) commitSeek() else pending = null
        poke()
    }

    private fun commitSeek() {
        val to = pending ?: return
        player?.seekTo(to)
        position = to
        pending = null
    }

    fun changeSpeed(value: Float) {
        player?.setPlaybackSpeed(value)
        refresh()
    }

    // ---- tracks --------------------------------------------------------------------

    private fun refreshTracks(tracks: Tracks) {
        val p = player ?: return
        subtitles = options(tracks, C.TRACK_TYPE_TEXT) { it.language.orEmpty() }
        subtitlesOff = C.TRACK_TYPE_TEXT in p.trackSelectionParameters.disabledTrackTypes || subtitles.none { it.selected }
        if (audioFromPlayer) audio = options(tracks, C.TRACK_TYPE_AUDIO) { null }
    }

    /** The playable tracks of a type; picking one is remembered by the language [remember] gives. */
    private fun options(tracks: Tracks, type: Int, remember: (Format) -> String?): List<TrackOption> =
        tracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
                val format = group.getTrackFormat(i)
                TrackOption(trackName(activity, format), trackDetail(format), group.isTrackSelected(i)) {
                    player?.let { p ->
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type, false)
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                            // Another quality is another stream: there the language finds the track again.
                            .apply { if (type == C.TRACK_TYPE_TEXT) setPreferredTextLanguage(format.language) }
                            .build()
                        val language = remember(format)
                        if (!language.isNullOrEmpty()) app.playback.update { it.copy(subtitleLanguage = language) }
                    }
                }
            }
        }

    fun turnSubtitlesOff() {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        app.playback.update { it.copy(subtitleLanguage = "") }
        subtitlesOff = true
    }

    /** Size and background of the subtitles, from the player's settings. */
    fun applySubtitleStyle() {
        val prefs = app.playback.value.value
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

    private var subtitlesUp = false

    /** How far above the bottom the subtitles on the screen place themselves; null when the view does. */
    private var placedMargin: Float? = null

    /** Subtitles move up, clear of the bar, while the controls are shown. */
    fun liftSubtitles(up: Boolean) {
        subtitlesUp = up
        placeSubtitles()
    }

    private fun placeSubtitles() {
        val view = playerView.subtitleView ?: return
        val normal = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
        if (view.height == 0) return
        val placed = placedMargin
        if (!subtitlesUp) {
            view.setBottomPaddingFraction(normal)
            // WebVTT lines would touch the edge of the picture.
            view.translationY = if (placed != null) -(EDGE_MARGIN - placed).coerceAtLeast(0f) * view.height else 0f
            return
        }
        val metrics = activity.resources.displayMetrics
        val bar = (if (isTv) TV_BAR_DP else BAR_DP) * metrics.density *
            // Only the times in the bar grow with the text size.
            (1f + (activity.resources.configuration.fontScale - 1f).coerceAtLeast(0f) * 0.2f)
        // The picture can end above the edge of the screen (a wide film, a phone held upright).
        val at = IntArray(2).also(view::getLocationInWindow)
        val screen = IntArray(2).also(playerView::getLocationInWindow)
        val below = (screen[1] + playerView.height) - (at[1] - view.translationY + view.height)
        val lift = liftFraction(bar - below, view.height.toFloat())
        view.setBottomPaddingFraction(if (placed == null) maxOf(normal, lift) else normal)
        view.translationY = if (placed != null) -(maxOf(lift, EDGE_MARGIN) - placed).coerceAtLeast(0f) * view.height else 0f
    }

    // ---- remote and keyboard ---------------------------------------------------------

    /**
     * Keys before the focused control gets them. With the controls hidden, Left and Right
     * seek and any other arrow or OK brings the controls up. True: the key is used up.
     */
    fun onKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down) poke()
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                if (down && event.repeatCount == 0) togglePlay()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> {
                if (down) {
                    player?.playWhenReady = event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                    show()
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) {
                    show(seekbar = true)
                    seekBy(if (event.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) -10 else 10)
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (down && event.repeatCount == 0) onNext?.invoke()
                return onNext != null
            }
            KeyEvent.KEYCODE_SPACE -> {
                if (down && event.repeatCount == 0) togglePlay()
                return true
            }
            // The remote's Info button, or I on a keyboard.
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_I -> {
                if (down && event.repeatCount == 0) cycleStats()
                return true
            }
        }
        if (visible || nextCard != null) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (down) {
                    show(seekbar = true)
                    seekBy(seekStep(event.repeatCount) * if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            -> {
                // The release shows them, so the same press cannot click Play as well.
                if (!down) show()
                true
            }
            else -> false
        }
    }
}

/** Seconds of one step of a held arrow key: 10, later 30, then a minute. */
internal fun seekStep(repeat: Int): Int = when {
    repeat < 10 -> 10
    repeat < 30 -> 30
    else -> 60
}

/** A seek target inside the video, a little before its end. */
internal fun clampSeek(to: Long, duration: Long): Long =
    if (duration > 0) to.coerceIn(0L, (duration - 500).coerceAtLeast(0)) else to.coerceAtLeast(0)

/** The part of a picture [height] high that the controls cover from below. */
internal fun liftFraction(covered: Float, height: Float): Float =
    if (height <= 0f) 0f else (covered / height).coerceIn(0f, 0.7f)

/** Height of the bar at the bottom with a little space above it. */
private const val BAR_DP = 112f
private const val TV_BAR_DP = 126f

/** Subtitles stay at least this far above the bottom of the picture. */
private const val EDGE_MARGIN = 0.05f

/**
 * How far above the bottom (part of the height) a subtitle with its own [line] ends; null
 * for one in the upper half or without a place. A line that is not a [fraction] of the
 * height is a row of text: -1 is the last one.
 */
internal fun placedMargin(line: Float, fraction: Boolean, anchoredAtEnd: Boolean): Float? = when {
    line == Cue.DIMEN_UNSET -> null
    !fraction -> if (line < 0f) 0f else null
    line <= 0.5f -> null
    else -> if (anchoredAtEnd) (1f - line).coerceAtLeast(0f) else 0f
}

/** Kept until the app closes, so the next film opens with the same statistics. */
private var lastStatsLevel = StatsLevel.Off

/** "12:05", "1:02:03". */
internal fun playerTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private val FORCED = Regex("[(\\[]?forced[)\\]]?", RegexOption.IGNORE_CASE)

/** "Polski – Lektor": the language, then the track's own title when it says more. */
internal fun trackName(context: Context, language: String?, title: String?, forced: Boolean): String {
    val name = languageName(context, language)
    // A title such as "pol (forced)" only repeats what the language and the mark say.
    val own = title?.let { if (forced) it.replace(FORCED, "").trim() else it }
        ?.takeIf { it.isNotBlank() && !repeatsLanguage(it, language, context.resources.configuration.locales[0]) }
    return listOfNotNull(
        name ?: if (own == null) context.getString(R.string.player_unknown_language) else null,
        own,
        if (forced) context.getString(R.string.forced_track) else null,
    ).joinToString(" – ")
}

@OptIn(UnstableApi::class)
private fun trackName(context: Context, format: Format): String =
    trackName(context, format.language, format.label, format.selectionFlags and C.SELECTION_FLAG_FORCED != 0)

private val LAYOUTS = mapOf(1 to "1.0", 2 to "2.0", 6 to "5.1", 7 to "6.1", 8 to "7.1")

/** "AC-3 5.1". */
internal fun audioDetail(codec: String?, channels: Int?): String? =
    listOfNotNull(
        codecName(codec),
        channels?.takeIf { it > 0 }?.let { LAYOUTS[it] ?: "${it}ch" },
    ).joinToString(" ").takeIf { it.isNotEmpty() }

@OptIn(UnstableApi::class)
private fun trackDetail(format: Format): String? {
    // Subtitles are parsed on loading: the original kind is then in `codecs`.
    val mime = format.codecs?.takeIf { it.contains('/') } ?: format.sampleMimeType
    return when (mime) {
        MimeTypes.APPLICATION_SUBRIP -> "SRT"
        MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_MP4VTT -> "VTT"
        MimeTypes.TEXT_SSA -> "ASS"
        MimeTypes.APPLICATION_PGS -> "PGS"
        MimeTypes.APPLICATION_VOBSUB -> "VobSub"
        MimeTypes.APPLICATION_TX3G -> "TX3G"
        else -> if (MimeTypes.isAudio(mime)) audioDetail(mime?.substringAfter('/')?.removePrefix("vnd."), format.channelCount) else null
    }
}
