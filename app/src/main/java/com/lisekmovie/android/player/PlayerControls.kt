package com.lisekmovie.android.player

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lisekmovie.android.R
import com.lisekmovie.android.ui.theme.Tokens
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Date

private val TopShade = Brush.verticalGradient(0f to Color(0xD9000000), 0.5f to Color(0x73000000), 1f to Color.Transparent)
private val BottomShade = Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0xA6000000), 1f to Color.Black)

/**
 * Controls of the web player over the video: title on top, gold seek bar with the time
 * left, and the buttons under it. On a touch screen Play and the 10 s jumps are large
 * and in the middle, where the thumbs reach; a tap shows or hides the controls and a
 * double tap on a side jumps 10 s.
 */
@Composable
internal fun PlayerControls(ui: PlayerUi, onBack: () -> Unit) {
    if (ui.inPictureInPicture) return
    val menu = ui.menu
    val shown = ui.visible && ui.nextCard == null

    // Stop reading codec and network counters while the overlay is hidden.
    val level = ui.statsLevel
    if (level != StatsLevel.Off && menu == null &&
        (level != StatsLevel.Full || ui.reconnecting == null)
    ) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(owner, ui, level) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    ui.stats = ui.onStats()
                    delay(1_000)
                }
            }
        }
    }

    // Only the visible timeline needs periodic updates. Player events and
    // playback reporting are independent of this composition.
    if (shown) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(owner, ui, ui.playing, ui.buffering) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ui.refreshTimeline()
                while (isActive && ui.playing && !ui.buffering) {
                    delay(250)
                    ui.refreshTimeline()
                }
            }
        }
    }

    // Hidden 3 s after the last touch (5 s with a remote), only while the video plays.
    LaunchedEffect(ui.visible, ui.touched, ui.playing, menu, ui.dragging) {
        if (!ui.visible || !ui.playing || menu != null || ui.dragging) return@LaunchedEffect
        delay(if (ui.isTv) 5_000 else 3_000)
        ui.hide()
    }
    LaunchedEffect(shown) { ui.liftSubtitles(shown) }

    // Back: the panel first, then the full statistics, then (with a remote) the controls, then the player.
    val fullStats = ui.statsLevel == StatsLevel.Full
    BackHandler(enabled = menu != null || ui.nextCard != null || fullStats || (ui.isTv && ui.visible && ui.playing)) {
        when {
            menu != null -> ui.open(null)
            ui.nextCard != null -> ui.onNextDismiss()
            fullStats -> ui.hideStats()
            else -> ui.hide()
        }
    }

    Box(Modifier.fillMaxSize()) {
        TouchSurface(ui)
        if (ui.buffering && ui.pending == null && ui.reconnecting == null) Buffering()
        JumpHint(ui)
        AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) { Controls(ui, onBack) }
        AnimatedVisibility(menu != null && shown, enter = fadeIn(), exit = fadeOut()) {
            // Keeps the last panel while it fades out.
            var last by remember { mutableStateOf(menu ?: PlayerMenu.Tracks) }
            if (menu != null) last = menu
            PlayerPanel(ui, last)
        }
        ui.nextCard?.let { NextUp(ui, it, Modifier.align(Alignment.BottomEnd)) }
        Stats(ui, shown)
        TopMessages(ui, shown, Modifier.align(Alignment.TopCenter))
        ui.reconnecting?.let { (title, attempt) -> Reconnecting(title, attempt) }
    }
}

/** "Reconnecting…" over a dimmed picture, while the stream is brought back. */
@Composable
private fun Reconnecting(title: String, attempt: String) {
    Column(
        Modifier.fillMaxSize().background(Color(0x99000000)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(Modifier.size(56.dp), color = Tokens.Gold, trackColor = Color.White.copy(alpha = 0.15f), strokeWidth = 4.dp)
        Spacer(Modifier.height(20.dp))
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(attempt, color = Tokens.TextBody, fontSize = 15.sp)
    }
}

/**
 * The statistics bar and a short notice, one under the other at the top: under the
 * title while the controls show, at the edge of the picture otherwise.
 */
@Composable
private fun TopMessages(ui: PlayerUi, shown: Boolean, modifier: Modifier) {
    // On a phone the full panel would lie over the buttons: while those show, its summary stands in.
    val bar = ui.statsLevel == StatsLevel.Bar || (ui.statsLevel == StatsLevel.Full && shown && !ui.isTv)
    val stats = ui.stats?.takeIf { bar && ui.menu == null }
    if (stats == null && ui.notice == null) return
    Column(
        modifier
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(top = if (shown) 88.dp else if (ui.isTv) 27.dp else 12.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        stats?.let { StatsBar(it, ui.isTv) }
        ui.notice?.let { Notice(it) }
    }
}

@Composable
private fun Notice(text: String) {
    Text(
        text,
        color = Color.White,
        fontSize = 15.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .background(Color(0xE6141414), RoundedCornerShape(12.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
    )
}

/**
 * The full statistics across the top: on a phone once the controls are hidden, on a TV
 * also with them, under the title. Hidden under an open panel.
 */
@Composable
private fun Stats(ui: PlayerUi, shown: Boolean) {
    val stats = ui.stats ?: return
    if (ui.statsLevel != StatsLevel.Full || ui.menu != null || ui.reconnecting != null) return
    if (shown && !ui.isTv) return
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(
                start = if (ui.isTv) 48.dp else 24.dp,
                end = if (ui.isTv) 48.dp else 24.dp,
                top = if (shown) 92.dp else if (ui.isTv) 27.dp else 12.dp,
                bottom = if (ui.isTv) 27.dp else 12.dp,
            ),
        contentAlignment = Alignment.TopStart,
    ) {
        // Three columns have no room for the largest text of a phone; a little larger still fits.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) {
            StatsPanel(stats, ui.isTv, Modifier.widthIn(max = 900.dp).fillMaxWidth())
        }
    }
}

@Composable
private fun TouchSurface(ui: PlayerUi) {
    var lastTap by remember { mutableStateOf(0L to 0) }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { at ->
                val side = if (at.x < size.width / 3f) -1 else if (at.x > size.width * 2 / 3f) 1 else 0
                val now = System.currentTimeMillis()
                if (side != 0 && lastTap.second == side && now - lastTap.first < 350) {
                    ui.seekBy(side * 10)
                    lastTap = now to side
                    return@detectTapGestures
                }
                lastTap = now to side
                // Paused with the full statistics on: a tap clears the way for them.
                if (ui.visible && (ui.playing || ui.statsLevel == StatsLevel.Full)) ui.hide() else ui.show()
            }
        },
    )
}

/** Shown only when a stall lasts, not on every seek. */
@Composable
private fun Buffering() {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(400)
        late = true
    }
    if (late) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(72.dp), color = Tokens.Gold, trackColor = Color.White.copy(alpha = 0.15f), strokeWidth = 4.dp)
        }
    }
}

/** "−20 s" on the side of the picture that was tapped. */
@Composable
private fun JumpHint(ui: PlayerUi) {
    val jump = ui.jump
    if (jump == 0 || ui.isTv) return
    Box(Modifier.fillMaxSize().padding(horizontal = 72.dp), contentAlignment = if (jump < 0) Alignment.CenterStart else Alignment.CenterEnd) {
        Text(
            (if (jump < 0) "−" else "+") + kotlin.math.abs(jump) + " s",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.background(Color(0x8C000000), CircleShape).padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun Controls(ui: PlayerUi, onBack: () -> Unit) {
    val play = remember { FocusRequester() }
    val seek = remember { FocusRequester() }
    val tracks = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { (if (ui.focusSeekbar) seek else play).requestFocus() } }
    // A closed panel gives the focus back to the button that opened it.
    var opened by remember { mutableStateOf<PlayerMenu?>(null) }
    LaunchedEffect(ui.menu) {
        val before = opened
        opened = ui.menu
        if (ui.menu == null && before != null) runCatching { (if (before == PlayerMenu.Tracks) tracks else settings).requestFocus() }
    }
    val side = if (ui.isTv) 48.dp else 20.dp
    val edge = if (ui.isTv) 27.dp else 12.dp

    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(TopShade)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = side - 8.dp, end = side, top = edge, bottom = 48.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ControlButton(R.drawable.ic_back, stringResource(R.string.back), onBack)
            Column(Modifier.weight(1f).padding(start = 8.dp, top = 8.dp)) {
                Text(ui.title, color = Color.White, fontSize = if (ui.isTv) 24.sp else 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ui.subtitle?.let { Text(it, color = Tokens.TextSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            ui.room?.let { RoomPill(ui, it) }
        }

        if (!ui.isTv) {
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
                JumpButton(R.drawable.ic_rewind, stringResource(R.string.player_rewind), { ui.seekBy(-10) }, 60.dp)
                PlayButton(ui, Modifier.focusRequester(play), 76.dp)
                JumpButton(R.drawable.ic_forward, stringResource(R.string.player_forward), { ui.seekBy(10) }, 60.dp)
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(BottomShade)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = side, end = side, top = 56.dp, bottom = edge),
        ) {
            val at = ui.pending ?: ui.position
            Row(verticalAlignment = Alignment.CenterVertically) {
                Seekbar(ui, Modifier.weight(1f).focusRequester(seek))
                Text(
                    "−" + playerTime(ui.duration - at),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (ui.isTv) {
                    PlayButton(ui, Modifier.focusRequester(play), 48.dp)
                    JumpButton(R.drawable.ic_rewind, stringResource(R.string.player_rewind), { ui.seekBy(-10) }, 48.dp)
                    JumpButton(R.drawable.ic_forward, stringResource(R.string.player_forward), { ui.seekBy(10) }, 48.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    playerTime(at) + " / " + playerTime(ui.duration),
                    color = Tokens.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
                if (ui.duration > 0) {
                    val end = Date(System.currentTimeMillis() + ((ui.duration - at) / ui.speed).toLong())
                    Text(
                        stringResource(R.string.player_ends_at, DateFormat.getTimeFormat(LocalContext.current).format(end)),
                        color = Tokens.TextBody,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                ui.onNext?.let { ControlButton(R.drawable.ic_next, stringResource(R.string.next_episode), it) }
                if (ui.audio.size > 1 || ui.subtitles.isNotEmpty()) {
                    ControlButton(
                        R.drawable.ic_subtitles,
                        stringResource(R.string.player_tracks),
                        { ui.open(PlayerMenu.Tracks) },
                        Modifier.focusRequester(tracks),
                        on = ui.menu == PlayerMenu.Tracks,
                    )
                }
                ControlButton(
                    R.drawable.ic_tune,
                    stringResource(R.string.player_settings),
                    { ui.open(PlayerMenu.Settings) },
                    Modifier.focusRequester(settings),
                    on = ui.menu == PlayerMenu.Settings,
                )
            }
        }
    }
}

/** The room and how many are in it; on a touch screen a tap copies its link. */
@Composable
private fun RoomPill(ui: PlayerUi, room: RoomBadge) {
    val copy = room.onCopy?.takeIf { !ui.isTv }
    Row(
        Modifier
            .padding(start = 16.dp, top = 6.dp)
            .clip(CircleShape)
            .background(Color(0x8C000000))
            .then(if (copy != null) Modifier.clickable(onClick = copy) else Modifier)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_users),
            contentDescription = room.members?.joinToString(", "),
            tint = if (room.failed) Tokens.Error else if (room.members == null) Tokens.TextMuted else Tokens.Gold,
            modifier = Modifier.size(18.dp),
        )
        val count = room.members?.let { "${it.size}  " }.orEmpty()
        Text(count + room.label, color = Color.White, fontSize = if (ui.isTv) 16.sp else 14.sp, maxLines = 1)
    }
}

/** A bare white icon in a round touch area; gold with a ring when focused, gold when [on]. */
@Composable
internal fun ControlButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    on: Boolean = false,
    inner: @Composable () -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (focused) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .then(if (focused) Modifier.border(2.dp, Tokens.Gold, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = if (on) Tokens.Gold else Color.White, modifier = Modifier.size(size * 0.58f))
        inner()
    }
}

@Composable
private fun PlayButton(ui: PlayerUi, modifier: Modifier, size: Dp) = ControlButton(
    if (ui.playing) R.drawable.ic_pause else R.drawable.ic_play,
    stringResource(if (ui.playing) R.string.player_pause else R.string.play),
    ui::togglePlay,
    modifier,
    size,
)

/** The round arrow with "10" in it. */
@Composable
private fun JumpButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, size: Dp) =
    ControlButton(icon, label, onClick, size = size) {
        // Part of the icon: it does not grow with the text size.
        val text = with(LocalDensity.current) { (size * 0.17f).toSp() }
        Text("10", color = Color.White, fontSize = text, lineHeight = text, fontWeight = FontWeight.Bold)
    }

/**
 * The gold seek bar: drag or tap with a finger, Left and Right with a remote. While
 * seeking, the frame and the time under the finger are shown above it.
 */
@Composable
private fun Seekbar(ui: PlayerUi, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val label = stringResource(R.string.player_seek)
    val at = ui.pending ?: ui.position
    fun part(ms: Long) = if (ui.duration > 0) (ms.toFloat() / ui.duration).coerceIn(0f, 1f) else 0f
    BoxWithConstraints(
        modifier
            .height(36.dp)
            .onKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) ui.togglePlay()
                        return@onKeyEvent true
                    }
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) ui.seekBy(step * seekStep(event.nativeKeyEvent.repeatCount))
                true
            }
            .focusable(interactionSource = interaction)
            .semantics {
                contentDescription = label
                stateDescription = playerTime(at)
                progressBarRangeInfo = ProgressBarRangeInfo(part(at), 0f..1f)
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    ui.drag(down.position.x / size.width)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            ui.dragEnd(commit = change != null)
                            break
                        }
                        ui.drag(change.position.x / size.width)
                        change.consume()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val active = focused || ui.dragging
        val bar = Modifier.fillMaxHeight()
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (active) 8.dp else 4.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.25f)),
        ) {
            Box(bar.fillMaxWidth(part(ui.buffered)).background(Color.White.copy(alpha = 0.35f)))
            Box(bar.fillMaxWidth(part(at)).background(Tokens.Gold))
        }
        val thumb = if (active) 18.dp else 12.dp
        if (active || !ui.isTv) {
            Box(
                Modifier
                    .offset(x = (maxWidth * part(at) - thumb / 2).coerceIn(0.dp, maxWidth - thumb))
                    .size(thumb)
                    .background(Tokens.Gold, CircleShape)
                    .then(if (focused) Modifier.border(2.dp, Color.White, CircleShape) else Modifier),
            )
        }
        ui.pending?.let { to -> Preview(ui, to, part(to), maxWidth) }
    }
}

/** The frame at [to] (when the server has previews) and its time, above the bar. */
@Composable
private fun Preview(ui: PlayerUi, to: Long, part: Float, barWidth: Dp) {
    val frame = ui.trickplay.frame(to / 1000.0)
    val width = if (frame == null) 72.dp else if (ui.isTv) 240.dp else 180.dp
    val height = if (frame == null) 28.dp else width * frame.height / frame.width.coerceAtLeast(1) + 28.dp
    Column(
        Modifier
            .offset(
                x = (barWidth * part - width / 2).coerceIn(0.dp, (barWidth - width).coerceAtLeast(0.dp)),
                y = -(height / 2 + 26.dp),
            )
            .requiredWidth(width)
            .requiredHeight(height), // taller than the bar it belongs to
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
    ) {
        if (frame != null) {
            Image(
                frame.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().weight(1f).clip(Tokens.RadiusMd).border(2.dp, Color.White.copy(alpha = 0.8f), Tokens.RadiusMd),
            )
        }
        Text(
            playerTime(to),
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.background(Color(0xD9000000), Tokens.RadiusSm).padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
