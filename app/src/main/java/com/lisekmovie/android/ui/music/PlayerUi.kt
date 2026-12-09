package com.lisekmovie.android.ui.music

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.audio.AudioState
import com.lisekmovie.android.audio.Repeat
import com.lisekmovie.android.data.Lyrics
import com.lisekmovie.android.data.formatDuration
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.settings.FocusSoon
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

/**
 * The bar under the page while music plays (desktop audio bar): cover, title and artist
 * (opens the full player), previous, play/pause, next and close.
 */
@Composable
fun MiniPlayer(app: LisekApp, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val state by app.audio.state.collectAsState()
    val track = state.current ?: return
    val dimens = LocalDimens.current
    Column(
        modifier
            .padding(horizontal = dimens.pageX, vertical = 8.dp)
            .widthIn(max = 900.dp)
            .fillMaxWidth()
            .border(1.dp, Tokens.Border, Tokens.RadiusLg)
            .background(Tokens.SurfaceRaised, Tokens.RadiusLg)
            .clip(Tokens.RadiusLg),
    ) {
        val duration = state.duration
        if (duration != null && duration > 0) ProgressLine((state.position / duration).toFloat(), Modifier.height(3.dp))
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.weight(1f).focusCard(onOpen, focusScale = 1f).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Cover(track.coverPath?.let(app.api::absolute), null, Modifier.size(44.dp).clip(Tokens.RadiusSm))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        state.error?.let { stringResource(R.string.music_player_failed) } ?: track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.error != null) Tokens.Error else Tokens.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconAction(R.drawable.ic_previous, stringResource(R.string.music_previous), app.audio::previous)
            IconAction(
                if (state.playing) R.drawable.ic_pause else R.drawable.ic_play,
                stringResource(if (state.playing) R.string.pause else R.string.play),
                app.audio::togglePause,
            )
            IconAction(R.drawable.ic_next, stringResource(R.string.music_next), app.audio::next)
            IconAction(R.drawable.ic_close, stringResource(R.string.music_close), app.audio::close)
        }
    }
}

private enum class Panel { None, Lyrics, Queue }

/** The full music player: cover, seek bar, controls, like, lyrics and the queue. */
@Composable
fun NowPlayingScreen(app: LisekApp, nav: Nav, onBack: () -> Unit) {
    val state by app.audio.state.collectAsState()
    val dimens = LocalDimens.current
    var panel by rememberSaveable { mutableStateOf(if (dimens.isTv) Panel.Queue else Panel.None) }
    val track = state.current
    LaunchedEffect(track == null) { if (track == null) onBack() }
    if (track == null) return
    val playFocus = remember { FocusRequester() }
    FocusSoon(playFocus)

    val controls = @Composable { m: Modifier ->
        Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Cover(
                track.coverPath?.let(app.api::absolute),
                track.album,
                Modifier.widthIn(max = if (dimens.isTv) 200.dp else 360.dp).fillMaxWidth().aspectRatio(1f).clip(Tokens.RadiusLg),
            )
            Text(track.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Tokens.TextPrimary, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (track.artist.isNotEmpty()) {
                    LinkText(track.artist, enabled = track.artistId.isNotEmpty()) { nav.artist(track.artistId) }
                }
                if (track.album.isNotEmpty()) {
                    Text("·", color = Tokens.TextSubtle)
                    LinkText(track.album, enabled = track.albumId.isNotEmpty()) { nav.album(track.albumId) }
                }
            }
            if (state.error != null) Text(stringResource(R.string.music_player_failed) + " " + state.error, color = Tokens.Error, style = MaterialTheme.typography.bodySmall)
            SeekBar(app, state)
            Transport(app, state, playFocus)
            Extras(app, state, panel) { panel = if (panel == it) Panel.None else it }
        }
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        if (dimens.isTv) {
            Row(Modifier.fillMaxSize().padding(dimens.pagePadding), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                controls(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()))
                Box(Modifier.weight(1f).fillMaxHeight()) { PanelContent(app, state, if (panel == Panel.None) Panel.Queue else panel) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = dimens.pageX, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth()) { IconAction(R.drawable.ic_back, stringResource(R.string.back), onBack) }
                controls(Modifier.fillMaxWidth())
                if (panel != Panel.None) {
                    Box(Modifier.fillMaxWidth().height(420.dp).padding(top = 16.dp)) { PanelContent(app, state, panel) }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun LinkText(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = Tokens.TextBody,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = (if (enabled) Modifier.focusCard(onClick, focusScale = 1f) else Modifier).padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
private fun SeekBar(app: LisekApp, state: AudioState) {
    val duration = state.duration ?: 0.0
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
        Slider(
            value = dragging ?: state.position.toFloat().coerceIn(0f, duration.toFloat().coerceAtLeast(0f)),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { app.audio.seekTo(it.toDouble()) }
                dragging = null
            },
            valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
            enabled = duration > 0,
            colors = SliderDefaults.colors(thumbColor = Tokens.Gold, activeTrackColor = Tokens.Gold, inactiveTrackColor = Tokens.White25),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatDuration(dragging?.toDouble() ?: state.position), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, modifier = Modifier.weight(1f))
            Text(formatDuration(state.duration), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        }
    }
}

@Composable
private fun Transport(app: LisekApp, state: AudioState, playFocus: FocusRequester) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Toggle(R.drawable.ic_shuffle, stringResource(R.string.music_shuffle), state.shuffle) { app.audio.setShuffle(!state.shuffle) }
        IconAction(R.drawable.ic_previous, stringResource(R.string.music_previous), app.audio::previous)
        LisekButton(
            stringResource(if (state.playing) R.string.pause else R.string.play),
            onClick = app.audio::togglePause,
            icon = if (state.playing) R.drawable.ic_pause else R.drawable.ic_play,
            modifier = Modifier.focusRequester(playFocus),
        )
        IconAction(R.drawable.ic_next, stringResource(R.string.music_next), app.audio::next)
        Toggle(
            if (state.repeat == Repeat.One) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
            stringResource(
                when (state.repeat) {
                    Repeat.Off -> R.string.music_repeat_off
                    Repeat.All -> R.string.music_repeat_all
                    Repeat.One -> R.string.music_repeat_one
                },
            ),
            state.repeat != Repeat.Off,
            app.audio::cycleRepeat,
        )
    }
}

/** An icon button that shows its on state with a gold dot under it. */
@Composable
private fun Toggle(icon: Int, label: String, on: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconAction(icon, label, onClick)
        Box(Modifier.size(5.dp).clip(Tokens.RadiusSm).background(if (on) Tokens.Gold else Tokens.Base))
    }
}

@Composable
private fun Extras(app: LisekApp, state: AudioState, panel: Panel, toggle: (Panel) -> Unit) {
    val track = state.current ?: return
    val likes by app.audio.likes.collectAsState()
    val liked = likes[track.id] ?: track.liked
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val failed = stringResource(R.string.music_action_failed)
    var addTo by remember { mutableStateOf(false) }
    val tv = LocalDimens.current.isTv
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Toggle(if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart, stringResource(if (liked) R.string.music_unlike else R.string.music_like), liked) {
            scope.launch {
                runCatching { app.audio.setLiked(track, !liked) }.onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
            }
        }
        Toggle(R.drawable.ic_lyrics, stringResource(R.string.music_lyrics), panel == Panel.Lyrics) { toggle(Panel.Lyrics) }
        Toggle(R.drawable.ic_queue, stringResource(R.string.music_queue), panel == Panel.Queue || (tv && panel == Panel.None)) { toggle(Panel.Queue) }
        Toggle(R.drawable.ic_plus, stringResource(R.string.music_add_to_playlist), false) { addTo = true }
    }
    if (addTo) AddToPlaylistDialog(app, listOf(track)) { addTo = false }
}

@Composable
private fun PanelContent(app: LisekApp, state: AudioState, panel: Panel) {
    when (panel) {
        Panel.Lyrics -> LyricsPanel(app, state)
        Panel.Queue -> QueuePanel(app, state)
        Panel.None -> Unit
    }
}

@Composable
private fun QueuePanel(app: LisekApp, state: AudioState) {
    val list = rememberLazyListState()
    LaunchedEffect(state.index) { if (state.index >= 0) list.scrollToItem(state.index) }
    Column {
        Text(stringResource(R.string.music_queue), style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, modifier = Modifier.padding(bottom = 8.dp))
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(state.queue, key = { _, e -> e.uid }) { i, entry ->
                val current = i == state.index
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).focusCard({ app.audio.jumpTo(i) }, focusScale = 1f)
                            .background(if (current) Tokens.White10 else Tokens.Base)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Cover(entry.track.coverPath?.let(app.api::absolute), null, Modifier.size(36.dp).clip(Tokens.RadiusSm))
                        Column(Modifier.weight(1f)) {
                            Text(entry.track.title, color = if (current) Tokens.Gold else Tokens.TextPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(entry.track.artist, color = Tokens.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(formatDuration(entry.track.durationSeconds), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle)
                    }
                    if (!current) IconAction(R.drawable.ic_close, stringResource(R.string.music_remove_from_queue), { app.audio.removeAt(i) })
                }
            }
        }
    }
}

@Composable
private fun LyricsPanel(app: LisekApp, state: AudioState) {
    val track = state.current ?: return
    var lyrics by remember(track.id) { mutableStateOf<Lyrics?>(null) }
    var loaded by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(track.id) {
        lyrics = runCatching { app.audio.lyrics(track) }.getOrNull()
        loaded = true
    }
    val lines = remember(lyrics) { lyrics?.lines().orEmpty() }
    val timed = lyrics?.timed == true
    val currentLine = if (timed) lines.indexOfLast { it.first <= state.position + 0.3 } else -1
    val list = rememberLazyListState()
    LaunchedEffect(currentLine) { if (currentLine > 2) list.animateScrollToItem(currentLine - 2) }
    Column {
        Text(stringResource(R.string.music_lyrics), style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, modifier = Modifier.padding(bottom = 8.dp))
        when {
            !loaded -> Text("…", color = Tokens.TextMuted)
            lines.isEmpty() -> Text(stringResource(R.string.music_no_lyrics), color = Tokens.TextMuted)
            // Focusable so the remote can scroll long lyrics.
            else -> LazyColumn(state = list, modifier = Modifier.focusCard({}, focusScale = 1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(lines) { i, (_, text) ->
                    Text(
                        text.ifEmpty { " " },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (i == currentLine) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            !timed -> Tokens.TextBody
                            i == currentLine -> Tokens.Gold
                            else -> Tokens.TextMuted
                        },
                    )
                }
            }
        }
    }
}
