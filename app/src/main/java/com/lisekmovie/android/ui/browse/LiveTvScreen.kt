package com.lisekmovie.android.ui.browse

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.LiveChannel
import com.lisekmovie.android.data.LiveProgram
import com.lisekmovie.android.player.LivePlayerActivity
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.NavKey
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live TV (web `/livetv`): the server's own channels and the IPTV ones as
 * cards with what is on now, filtered by channel group. A card opens the
 * live player, which zaps through the same list.
 */
@Composable
fun LiveTvScreen(app: LisekApp, nav: Nav, resumeTick: Int) {
    val dimens = LocalDimens.current
    val context = LocalContext.current
    val libraries = rememberLibraries(app)
    val load = rememberLoad("live-channels") { app.api.liveChannels() }
    LaunchedEffect(resumeTick) { if (resumeTick > 0) load.reload(silent = true) }
    val state by load.state.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().background(Tokens.Base)) {
        TopBar(libraries, NavKey.LIVE_TV, nav, liveTv = true)
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(R.string.live_load_failed), { load.reload() })
            is Load.Ok -> {
                val groups = s.value.mapNotNull { it.groupTitle?.takeIf { g -> g.isNotBlank() } }.distinct()
                val shown = s.value.filter { group == null || it.groupTitle == group }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (dimens.isTv) 260.dp else 170.dp),
                    contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            Text(
                                stringResource(R.string.nav_live_tv),
                                style = MaterialTheme.typography.headlineMedium,
                                color = Tokens.TextPrimary,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            if (groups.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item { ChoiceChip(stringResource(R.string.live_all_channels), group == null, { group = null }) }
                                    items(groups) { g -> ChoiceChip(g, g == group, { group = g }) }
                                }
                            }
                        }
                    }
                    if (s.value.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(stringResource(R.string.live_no_channels), color = Tokens.TextMuted, modifier = Modifier.padding(vertical = 24.dp))
                        }
                    }
                    itemsIndexed(shown, key = { _, c -> (if (c.own) "own-" else "iptv-") + c.id }) { index, channel ->
                        ChannelCard(app, channel) { context.startActivity(LivePlayerActivity.intent(context, shown, index)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelCard(app: LisekApp, channel: LiveChannel, onClick: () -> Unit) {
    val context = LocalContext.current
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .focusCard(onClick, shape = Tokens.RadiusMd)
                .background(Tokens.Surface),
            contentAlignment = Alignment.Center,
        ) {
            if (channel.logoUrl != null) {
                AsyncImage(
                    app.api.absolute(channel.logoUrl),
                    channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                )
            } else {
                Text(channel.name, style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, maxLines = 2, modifier = Modifier.padding(12.dp))
            }
            channel.now?.let { now ->
                progressOf(now)?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(8.dp)) }
            }
        }
        Text(
            listOfNotNull(channel.number?.takeIf { it.isNotBlank() }, channel.name).joinToString("  "),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Tokens.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            channel.now?.let { stringResource(R.string.live_now) + ": " + it.title } ?: stringResource(R.string.live_no_guide),
            style = MaterialTheme.typography.bodySmall,
            color = Tokens.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        channel.next?.let { next ->
            val at = parseTime(next.startsAt)?.let { DateFormat.getTimeFormat(context).format(it) }
            if (at != null) {
                Text(
                    stringResource(R.string.live_next_up, at, next.title),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.TextSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** How far the programme on air is, 0..1; null when its times are unknown. */
private fun progressOf(program: LiveProgram): Float? {
    val start = parseTime(program.startsAt)?.time ?: return null
    val end = parseTime(program.endsAt)?.time ?: return null
    if (end <= start) return null
    return ((System.currentTimeMillis() - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}

/** ISO-8601 from the server ("2026-12-09T18:00:00Z", fractions and offsets too); java.time needs API 26. */
private fun parseTime(value: String): Date? {
    if (value.isBlank()) return null
    val plain = value.replace(Regex("\\.\\d+"), "").replace(Regex("Z$"), "+00:00")
    return runCatching { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(plain) }.getOrNull()
}
