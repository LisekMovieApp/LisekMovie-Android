package com.lisekmovie.android.player

import androidx.compose.ui.platform.LocalDensity
import java.text.NumberFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lisekmovie.android.R
import com.lisekmovie.android.data.PlaybackPrefs
import com.lisekmovie.android.data.SubtitleSize
import com.lisekmovie.android.ui.theme.Tokens

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** While [open], the focus of a remote cannot leave a panel or card: Back closes it. */
private fun Modifier.keepFocus(open: () -> Boolean) = focusProperties { onExit = { if (open()) cancelFocusChange() } }.focusGroup()

/**
 * Side panel of the web player (TrackMenu): audio and subtitles next to each other, or
 * quality, subtitle look and speed. It opens on the chosen option; a tap outside or
 * Back closes it.
 */
@Composable
internal fun PlayerPanel(ui: PlayerUi, menu: PlayerMenu) {
    val first = remember(menu) { FocusRequester() }
    LaunchedEffect(menu) { runCatching { first.requestFocus() } }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickableQuietly { ui.open(null) }
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(if (ui.isTv) 27.dp else 12.dp),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Column(
            Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth(0.8f)
                .heightIn(max = 480.dp)
                .clip(Tokens.RadiusXl)
                .background(Color(0xF50A0A0A))
                .border(1.dp, Tokens.White10, Tokens.RadiusXl)
                .clickableQuietly { }
                // Fading out it must let the focus go back to the button that opened it.
                .keepFocus { ui.menu != null },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (menu == PlayerMenu.Tracks) R.string.player_tracks else R.string.player_settings),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                ControlButton(R.drawable.ic_close, stringResource(R.string.menu_close), { ui.open(null) }, size = 44.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Tokens.White10))
            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                if (menu == PlayerMenu.Tracks) TracksBody(ui, first) else SettingsBody(ui, first)
            }
        }
    }
}

/** Takes taps without a ripple and without being a stop for a remote. */
@Composable
private fun Modifier.clickableQuietly(onClick: () -> Unit): Modifier =
    focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)

@Composable
private fun TracksBody(ui: PlayerUi, first: FocusRequester) {
    val audio = ui.audio
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (audio.isNotEmpty()) {
            Column(Modifier.weight(1f).focusGroup()) {
                Heading(stringResource(R.string.audio_track))
                val start = audio.indexOfFirst { it.selected }.coerceAtLeast(0)
                audio.forEachIndexed { i, track ->
                    OptionLine(track.name, track.detail, track.selected, if (i == start) Modifier.focusRequester(first) else Modifier) {
                        ui.open(null)
                        track.pick()
                    }
                }
            }
        }
        Column(Modifier.weight(1f).focusGroup()) {
            Heading(stringResource(R.string.player_subtitles))
            OptionLine(
                stringResource(R.string.player_subtitles_off),
                null,
                ui.subtitlesOff,
                if (audio.isEmpty()) Modifier.focusRequester(first) else Modifier,
                ui::turnSubtitlesOff,
            )
            ui.subtitles.forEach { OptionLine(it.name, it.detail, it.selected && !ui.subtitlesOff, onClick = it.pick) }
        }
    }
}

@Composable
private fun SettingsBody(ui: PlayerUi, first: FocusRequester) {
    val context = LocalContext.current
    val prefs by ui.app.playback.value.collectAsState()
    val qualities = ui.qualities
    // With large text a line of five names does not fit.
    val largeText = LocalDensity.current.fontScale > 1.3f
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (qualities.size > 1) {
            Column {
                Heading(stringResource(R.string.stream_quality))
                val perLine = if (largeText) 3 else 5
                qualities.chunked(perLine).forEach { line ->
                    Tiles {
                        line.forEach { q ->
                            val on = q == ui.quality
                            Tile(on, { ui.onQuality(q) }, if (on) Modifier.focusRequester(first) else Modifier) {
                                Text(
                                    if (q == Quality.Original) context.getString(R.string.quality_original) else q.id,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                                q.maxBitrateKbps?.let {
                                    val mbps = if (it % 1000 == 0) (it / 1000).toString() else "%.1f".format(it / 1000f)
                                    Text(stringResource(R.string.player_mbps, mbps), color = Tokens.TextMuted, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                        repeat(perLine - line.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Column {
            Heading(stringResource(R.string.player_subtitle_size))
            Tiles {
                SubtitleSize.entries.forEachIndexed { i, size ->
                    val on = prefs.subtitleSize == size
                    val name = stringResource(listOf(R.string.subs_small, R.string.subs_medium, R.string.subs_large)[i])
                    Tile(
                        on,
                        {
                            ui.app.playback.update { it.copy(subtitleSize = size) }
                            ui.applySubtitleStyle()
                        },
                        (if (on && qualities.size < 2) Modifier.focusRequester(first) else Modifier).semantics { contentDescription = name },
                        white = true,
                    ) { Text("Aa", color = if (on) Color.Black else Color.White, fontSize = (14 + i * 5).sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        Column {
            Heading(stringResource(R.string.player_subtitle_background))
            Tiles {
                PlaybackPrefs.BACKGROUNDS.forEach { value ->
                    Tile(prefs.subtitleBackground == value, {
                        ui.app.playback.update { it.copy(subtitleBackground = value) }
                        ui.applySubtitleStyle()
                    }) {
                        Box(Modifier.clip(Tokens.RadiusSm).background(Color(0xFF737373)).padding(3.dp)) {
                            Text(
                                "Aa",
                                color = Color.White,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.background(Color.Black.copy(alpha = value / 100f)).padding(horizontal = 6.dp),
                            )
                        }
                        Text("$value%", color = Tokens.TextBody, fontSize = 11.sp)
                    }
                }
            }
        }
        OptionLine(stringResource(R.string.stats_title), null, ui.statsLevel != StatsLevel.Off, onClick = ui::toggleStatsFromMenu)
        Column {
            Heading(stringResource(R.string.player_speed))
            Tiles {
                SPEEDS.forEach { value ->
                    Tile(ui.speed == value, { ui.changeSpeed(value) }) {
                        // "1,25×": as the language writes it.
                        Text(NumberFormat.getInstance().format(value) + "×", color = Color.White, fontSize = 14.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text.uppercase(),
    color = Tokens.TextMuted,
    fontSize = 12.sp,
    letterSpacing = 1.2.sp,
    fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 6.dp),
)

/** A check for the chosen one, the name and a quieter second line. */
@Composable
private fun OptionLine(name: String, detail: String?, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .clip(Tokens.RadiusLg)
            .background(if (focused) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .then(if (focused) Modifier.border(2.dp, Tokens.Gold, Tokens.RadiusLg) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .semantics {
                role = Role.RadioButton
                selected = on
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp)) {
            if (on) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Tokens.Gold)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                name,
                color = if (on) Color.White else Tokens.TextBody,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) Text(detail, color = Tokens.TextSubtle, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
    }
}

@Composable
private fun Tiles(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(bottom = 6.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)

/** One choice of a row of equal tiles: gold edge when chosen, or [white] filled. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.Tile(
    on: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    white: Boolean = false,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(
        modifier
            .weight(1f)
            .fillMaxHeight()
            .heightIn(min = 54.dp)
            .clip(Tokens.RadiusLg)
            .background(if (on && white) Color.White else Color.White.copy(alpha = if (focused) 0.2f else if (on) 0.1f else 0f))
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused || (on && !white)) Tokens.Gold else Color.White.copy(alpha = 0.2f),
                Tokens.RadiusLg,
            )
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .semantics {
                role = Role.RadioButton
                selected = on
            },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/**
 * "Next episode" in the corner at the end of an episode (web NextUp): its picture,
 * number and title. Play fills with gold as the countdown runs and has the focus.
 */
@Composable
internal fun NextUp(ui: PlayerUi, card: NextCard, modifier: Modifier = Modifier) {
    val play = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { play.requestFocus() } }
    Column(
        modifier
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(if (ui.isTv) 48.dp else 24.dp)
            .width(400.dp)
            .clip(Tokens.RadiusXl)
            .background(Color(0xF20A0A0A))
            .border(1.dp, Color.White.copy(alpha = 0.15f), Tokens.RadiusXl)
            .keepFocus { ui.nextCard != null }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AsyncImage(
                model = card.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(140.dp).aspectRatio(16f / 9f).clip(Tokens.RadiusMd).background(Tokens.Surface),
            )
            Column {
                Text(
                    stringResource(R.string.next_episode).uppercase(),
                    color = Tokens.Gold,
                    fontSize = 11.sp,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                card.label?.let { Text(it, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                card.title?.let { Text(it, color = Tokens.TextBody, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                card.secondsLeft?.let { Text(stringResource(R.string.next_in, it), color = Tokens.TextBody, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val filled = card.secondsLeft?.let { 1f - it.toFloat() / NEXT_UP_SECONDS } ?: 0f
            CardButton(stringResource(R.string.player_play_now), { ui.onNext?.invoke() }, Modifier.weight(1f).focusRequester(play), filled)
            CardButton(stringResource(R.string.player_watch_credits), { ui.onNextDismiss() })
        }
    }
}

/** White (with a gold part) for Play, grey for the other one. */
@Composable
private fun CardButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Float? = null) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .height(46.dp)
            .clip(Tokens.RadiusMd)
            .background(if (filled != null) Color.White else Color.White.copy(alpha = if (focused) 0.25f else 0.12f))
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .then(if (focused) Modifier.border(3.dp, Tokens.Gold, Tokens.RadiusMd) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (filled != null) Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(filled).background(Tokens.Gold))
        Text(
            text,
            color = if (filled != null) Color.Black else Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}
