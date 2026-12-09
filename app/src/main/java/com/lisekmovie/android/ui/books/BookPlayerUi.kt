package com.lisekmovie.android.ui.books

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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.audio.BookPlayer
import com.lisekmovie.android.audio.BookState
import com.lisekmovie.android.data.formatDuration
import com.lisekmovie.android.data.speedLabel
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.music.Cover
import com.lisekmovie.android.ui.settings.FocusSoon
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

/** The bar under the page while a book plays: cover, title and chapter, −15 s, play/pause, +30 s, close. */
@Composable
fun BookMiniPlayer(app: LisekApp, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val state by app.book.state.collectAsState()
    val detail = state.detail ?: return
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
        if (state.duration > 0) ProgressLine((state.position / state.duration).toFloat(), Modifier.height(3.dp))
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.weight(1f).focusCard(onOpen, focusScale = 1f).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Cover(detail.book.coverPath?.let(app.api::absolute), null, Modifier.size(44.dp).clip(Tokens.RadiusSm), icon = R.drawable.ic_headphones)
                Column(Modifier.weight(1f)) {
                    Text(detail.book.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        state.error?.let { stringResource(R.string.music_player_failed) }
                            ?: detail.chapters.getOrNull(state.chapter)?.title ?: detail.book.author.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.error != null) Tokens.Error else Tokens.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SkipAction(back = true) { app.book.skip(-BookPlayer.SKIP_BACK) }
            IconAction(
                if (state.playing) R.drawable.ic_pause else R.drawable.ic_play,
                stringResource(if (state.playing) R.string.pause else R.string.play),
                app.book::togglePause,
            )
            SkipAction(back = false) { app.book.skip(BookPlayer.SKIP_FORWARD) }
            IconAction(R.drawable.ic_close, stringResource(R.string.music_close), app.book::close)
        }
    }
}

/** −15 s / +30 s: the replay arrow (mirrored forward) over the seconds. */
@Composable
private fun SkipAction(back: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (back) R.string.books_skip_back else R.string.books_skip_forward)
    Box(contentAlignment = Alignment.Center) {
        IconAction(R.drawable.ic_replay, label, onClick, Modifier.graphicsLayer { if (!back) scaleX = -1f })
        Text(
            if (back) "15" else "30",
            style = MaterialTheme.typography.labelSmall,
            color = Tokens.TextPrimary,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private enum class BookPanel { Chapters, Bookmarks }

/** The full audiobook player: cover, chapter, seek bar, controls, speed, chapters and bookmarks. */
@Composable
fun BookPlayerScreen(app: LisekApp, nav: Nav, onBack: () -> Unit) {
    val state by app.book.state.collectAsState()
    val dimens = LocalDimens.current
    val detail = state.detail
    LaunchedEffect(detail == null) { if (detail == null) onBack() }
    if (detail == null) return
    var panel by rememberSaveable { mutableStateOf(BookPanel.Chapters) }
    val playFocus = remember { FocusRequester() }
    FocusSoon(playFocus)

    val controls = @Composable { m: Modifier ->
        Column(m, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Cover(
                detail.book.coverPath?.let(app.api::absolute),
                detail.book.title,
                Modifier.widthIn(max = if (dimens.isTv) 200.dp else 320.dp).fillMaxWidth().aspectRatio(1f).clip(Tokens.RadiusLg),
                icon = R.drawable.ic_headphones,
            )
            Text(
                detail.book.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = Tokens.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.focusCard({ nav.audiobook(detail.book.id) }, focusScale = 1f).padding(horizontal = 4.dp),
            )
            val sub = listOfNotNull(detail.book.author, detail.chapters.getOrNull(state.chapter)?.title).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyLarge, color = Tokens.TextBody, textAlign = TextAlign.Center)
            if (state.error != null) Text(stringResource(R.string.music_player_failed) + " " + state.error, color = Tokens.Error, style = MaterialTheme.typography.bodySmall)
            BookSeekBar(app, state)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconAction(R.drawable.ic_previous, stringResource(R.string.books_prev_chapter), app.book::previousChapter)
                SkipAction(back = true) { app.book.skip(-BookPlayer.SKIP_BACK) }
                LisekButton(
                    stringResource(if (state.playing) R.string.pause else R.string.play),
                    onClick = app.book::togglePause,
                    icon = if (state.playing) R.drawable.ic_pause else R.drawable.ic_play,
                    modifier = Modifier.focusRequester(playFocus),
                )
                SkipAction(back = false) { app.book.skip(BookPlayer.SKIP_FORWARD) }
                IconAction(R.drawable.ic_next, stringResource(R.string.books_next_chapter), app.book::nextChapter)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(stringResource(R.string.books_speed) + " " + speedLabel(state.speed), state.speed != 1f, app.book::cycleSpeed)
                ChoiceChip(stringResource(R.string.books_chapters), panel == BookPanel.Chapters, { panel = BookPanel.Chapters })
                ChoiceChip(stringResource(R.string.books_bookmarks), panel == BookPanel.Bookmarks, { panel = BookPanel.Bookmarks })
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        if (dimens.isTv) {
            Row(Modifier.fillMaxSize().padding(dimens.pagePadding), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                controls(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()))
                Box(Modifier.weight(1f).fillMaxHeight()) { PanelContent(app, state, panel) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = dimens.pageX, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth()) { IconAction(R.drawable.ic_back, stringResource(R.string.back), onBack) }
                controls(Modifier.fillMaxWidth())
                Box(Modifier.fillMaxWidth().height(420.dp).padding(top = 16.dp)) { PanelContent(app, state, panel) }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun BookSeekBar(app: LisekApp, state: BookState) {
    val duration = state.duration
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
        Slider(
            value = dragging ?: state.position.toFloat().coerceIn(0f, duration.toFloat().coerceAtLeast(0f)),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { app.book.seekTo(it.toDouble()) }
                dragging = null
            },
            valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
            enabled = duration > 0,
            colors = SliderDefaults.colors(thumbColor = Tokens.Gold, activeTrackColor = Tokens.Gold, inactiveTrackColor = Tokens.White25),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatDuration(dragging?.toDouble() ?: state.position), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, modifier = Modifier.weight(1f))
            // Time left at this speed, as other audiobook players show it.
            val left = (duration - state.position).coerceAtLeast(0.0) / state.speed
            Text("−" + formatDuration(left), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        }
    }
}

@Composable
private fun PanelContent(app: LisekApp, state: BookState, panel: BookPanel) {
    val detail = state.detail ?: return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val failed = stringResource(R.string.music_action_failed)
    val list = rememberLazyListState()
    val current = state.chapter
    LaunchedEffect(panel, current) { if (panel == BookPanel.Chapters && current > 2) list.animateScrollToItem(current - 2) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            Text(
                stringResource(if (panel == BookPanel.Chapters) R.string.books_chapters else R.string.books_bookmarks),
                style = MaterialTheme.typography.titleMedium,
                color = Tokens.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            if (panel == BookPanel.Bookmarks) {
                LisekButton(
                    stringResource(R.string.books_add_bookmark, formatDuration(state.position)),
                    onClick = { scope.launch { runCatching { app.book.addBookmark() }.onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() } } },
                    primary = false,
                    icon = R.drawable.ic_bookmark,
                )
            }
        }
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (panel == BookPanel.Chapters) {
                if (detail.chapters.isEmpty()) item { Text(stringResource(R.string.books_no_chapters), color = Tokens.TextMuted) }
                items(detail.chapters.size) { i ->
                    val chapter = detail.chapters[i]
                    PlaceRow(chapter.title.ifBlank { "${i + 1}" }, formatDuration(chapter.startSeconds), i == current) { app.book.seekTo(chapter.startSeconds) }
                }
            } else {
                if (detail.bookmarks.isEmpty()) item { Text(stringResource(R.string.books_no_bookmarks), color = Tokens.TextMuted) }
                items(detail.bookmarks.size) { i ->
                    val bookmark = detail.bookmarks[i]
                    PlaceRow(
                        bookmark.note?.takeIf { it.isNotBlank() } ?: (detail.chapters.getOrNull(detail.chapterAt(bookmark.positionSeconds))?.title ?: ""),
                        formatDuration(bookmark.positionSeconds),
                        false,
                        trailing = { DeleteBookmarkButton(app, bookmark) },
                    ) { app.book.seekTo(bookmark.positionSeconds) }
                }
            }
        }
    }
}
