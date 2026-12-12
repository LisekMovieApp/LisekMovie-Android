package com.lisekmovie.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Audiobook
import com.lisekmovie.android.data.HomeFeed
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.data.WatchState
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.books.BookCard
import com.lisekmovie.android.ui.books.EbookCard
import com.lisekmovie.android.data.Ebook
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.MediaRow
import com.lisekmovie.android.ui.components.NavKey
import com.lisekmovie.android.ui.components.PosterCard
import com.lisekmovie.android.ui.components.Top10Card
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.lisekmovie.android.tv.TvHome

data class HomeData(
    val feed: HomeFeed,
    val continueWatching: List<WatchState>,
    val continueListening: List<Audiobook> = emptyList(),
    val libraries: List<Library>,
    val continueReading: List<Ebook> = emptyList(),
)

/** Navigation callbacks shared by the signed-in screens. */
data class Nav(
    val home: () -> Unit,
    val library: (Library) -> Unit,
    val details: (String) -> Unit,
    val play: (itemId: String, startOver: Boolean) -> Unit,
    /** Plays from [seconds] (a scene). */
    val playAt: (itemId: String, seconds: Double) -> Unit,
    val switchServer: () -> Unit,
    val logout: () -> Unit,
    val search: () -> Unit,
    val myList: () -> Unit,
    val person: (String) -> Unit,
    val collection: (String) -> Unit,
    val liveTv: () -> Unit,
    /** Settings and "about" (updates). */
    val settings: () -> Unit = {},
    val album: (String) -> Unit = {},
    val artist: (String) -> Unit = {},
    val playlist: (String) -> Unit = {},
    /** The full music (or audiobook) player. */
    val nowPlaying: () -> Unit = {},
    val audiobook: (String) -> Unit = {},
    /** Plays with the audio stream and subtitles picked on the details page (null: settings). */
    val playWith: (itemId: String, startOver: Boolean, audio: Int?, subtitle: String?) -> Unit = { id, startOver, _, _ -> play(id, startOver) },
    val ebook: (String) -> Unit = {},
    /** Opens the reader on one file of a book. */
    val read: (bookId: String, fileId: String) -> Unit = { _, _ -> },
    /** Films and episodes saved on this phone. */
    val downloads: () -> Unit = {},
)

/** Home: hero, continue watching, Top 10 and the server's rows (`GET /api/home`). */
@Composable
fun HomeScreen(app: LisekApp, nav: Nav, resumeTick: Int) {
    val load = rememberLoad("home") {
        coroutineScope {
            val feed = async { app.api.home() }
            val list = async { runCatching { app.api.watchList() }.getOrDefault(emptyList()) }
            val libraries = async { app.api.libraries().filter { it.isShown } }
            val books = async { runCatching { app.api.audiobooksContinue() }.getOrDefault(emptyList()) }
            val reading = async { runCatching { app.api.ebooksContinue() }.getOrDefault(emptyList()) }
            HomeData(feed.await(), list.await().filter { it.inProgress }, books.await(), libraries.await(), reading.await()).also { data ->
                // The TV home screen: Watch Next and the app's channel follow this page.
                app.appScope.launch { TvHome.update(app, data.continueWatching, data.feed.top10.ifEmpty { data.feed.recentlyAdded }) }
            }
        }
    }
    // Back from the player: refresh "continue watching" quietly.
    LaunchedEffect(resumeTick) { if (resumeTick > 0) load.reload(silent = true) }
    val state by load.state.collectAsState()

    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(
                stringResource(errorMessage(s.error).takeIf { it != R.string.error_generic } ?: R.string.load_failed),
                { load.reload() },
                // Without the page there is no top bar: the way to the server list (and its certificate).
                onServers = nav.switchServer,
                // Offline: what is saved on the phone still plays.
                onDownloads = if (hasDownloads(app)) nav.downloads else null,
            )
            is Load.Ok -> HomeContent(app, s.value, nav)
        }
    }
}

@Composable
private fun HomeContent(app: LisekApp, data: HomeData, nav: Nav) {
    val dimens = LocalDimens.current
    val listState = rememberLazyListState()
    val heroFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { heroFocus.requestFocus() }
        // Focusing Play scrolls the top bar off screen; at the top of the page keep it in view.
        delay(300)
        if (listState.firstVisibleItemIndex <= 1) listState.scrollToItem(0)
    }
    fun open(item: MediaItem) = nav.details(item.id)
    val clean = { items: List<MediaItem> -> items.filterNot { it.isCollection } }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(dimens.rowGap / 2)) {
        item {
            TopBar(data.libraries, NavKey.HOME, nav)
        }
        data.feed.hero?.let { hero ->
            item {
                Hero(
                    app = app,
                    item = hero,
                    playFocus = heroFocus,
                    onPlay = { if (hero.isSeries) nav.details(hero.id) else nav.play(hero.id, false) },
                    onInfo = { nav.details(hero.id) },
                )
            }
        }
        if (data.continueWatching.isNotEmpty()) {
            item {
                MediaRow(stringResource(R.string.row_continue)) {
                    items(data.continueWatching, key = { it.id }) { entry ->
                        val minutes = stringResource(R.string.minutes_left, entry.minutesLeft)
                        val caption = if (entry.season != null && entry.episode != null) {
                            stringResource(R.string.episode_short, entry.season, entry.episode) + " · " + minutes
                        } else {
                            minutes
                        }
                        LandscapeCard(
                            imageUrl = app.api.absolute("/api/media/${entry.id}/backdrop"),
                            title = entry.title,
                            caption = caption,
                            progress = entry.progress,
                            onClick = { nav.play(entry.id, false) },
                        )
                    }
                }
            }
        }
        if (data.continueListening.isNotEmpty()) {
            item {
                MediaRow(stringResource(R.string.row_continue_listening)) {
                    items(data.continueListening, key = { "ab-" + it.id }) { book ->
                        BookCard(app, book, { nav.audiobook(book.id) })
                    }
                }
            }
        }
        if (data.continueReading.isNotEmpty()) {
            item {
                MediaRow(stringResource(R.string.row_continue_reading)) {
                    items(data.continueReading, key = { "eb-" + it.id }) { book ->
                        EbookCard(app, book, { nav.ebook(book.id) })
                    }
                }
            }
        }
        val top10 = clean(data.feed.top10)
        if (top10.isNotEmpty()) {
            item {
                MediaRow(stringResource(R.string.row_top10)) {
                    itemsIndexed(top10, key = { _, it -> it.id }) { index, item ->
                        Top10Card(index + 1, app.api.absolute(item.posterUrl), item.title) { open(item) }
                    }
                }
            }
        }
        val rows = listOf(
            R.string.row_recently_added to clean(data.feed.recentlyAdded),
            R.string.row_recommended to clean(data.feed.recommended),
            R.string.row_popular to clean(data.feed.popular),
        )
        for ((title, rowItems) in rows) {
            if (rowItems.isEmpty()) continue
            item(key = title) {
                MediaRow(stringResource(title)) {
                    items(rowItems, key = { it.id }) { item ->
                        PosterCard(
                            imageUrl = app.api.absolute(item.posterUrl),
                            title = item.title,
                            subtitle = item.year?.toString(),
                            badge = badgeLabel(item.badge),
                            onClick = { open(item) },
                        )
                    }
                }
            }
        }
        if (data.feed.hero == null && top10.isEmpty() && rows.all { it.second.isEmpty() }) {
            item {
                Text(
                    stringResource(R.string.empty_library),
                    color = Tokens.TextMuted,
                    modifier = Modifier.fillMaxWidth().padding(48.dp),
                )
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

/**
 * HeroBanner of the web panel: backdrop with scrims (top, left, bottom to the
 * page colour), title logo or title, type and year, overview, Play / More info.
 */
@Composable
private fun Hero(app: LisekApp, item: MediaItem, playFocus: FocusRequester, onPlay: () -> Unit, onInfo: () -> Unit) {
    val dimens = LocalDimens.current
    val heroModifier = if (dimens.isTv) {
        Modifier.fillMaxWidth().height(320.dp)
    } else {
        // A 4:5 band in portrait; in landscape it stays shorter than the screen so the
        // title and buttons are not pushed below it.
        val screen = LocalConfiguration.current
        val height = (screen.screenWidthDp * 5f / 4f).coerceIn(420f, 560f)
            .coerceAtMost(screen.screenHeightDp * 0.7f)
        Modifier.fillMaxWidth().height(height.dp)
    }
    Box(heroModifier) {
        AsyncImage(
            model = app.api.absolute(item.backdropUrl),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xBF000000), 0.25f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xD9000000), 0.5f to Color(0x59000000), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Tokens.Base)))
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = dimens.pageX, vertical = 16.dp)
                .widthIn(max = 560.dp),
        ) {
            if (item.logoUrl.isNotBlank()) {
                AsyncImage(
                    model = app.api.absolute(item.logoUrl),
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier.heightIn(max = if (dimens.isTv) 96.dp else 80.dp).widthIn(max = 320.dp),
                )
            } else {
                Text(item.title, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, color = Tokens.TextPrimary, lineHeight = 38.sp)
            }
            Spacer(Modifier.height(8.dp))
            val kind = stringResource(if (item.isSeries) R.string.type_series else R.string.type_movie)
            Text(
                listOfNotNull(kind, item.year?.toString()).joinToString(" · "),
                color = Tokens.Gold,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            item.overview?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = Tokens.TextBody, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LisekButton(stringResource(R.string.play), onPlay, icon = R.drawable.ic_play, modifier = Modifier.focusRequester(playFocus))
                LisekButton(stringResource(R.string.more_info), onInfo, primary = false, icon = R.drawable.ic_info)
            }
        }
    }
}

/** The server sends badge codes; the cards show them as words, as the web panel does. */
@Composable
private fun badgeLabel(code: String?): String? = when (code) {
    "new_series" -> stringResource(R.string.badge_new_series)
    "new_season" -> stringResource(R.string.badge_new_season)
    "new_episodes" -> stringResource(R.string.badge_new_episodes)
    "new_movie" -> stringResource(R.string.badge_new_movie)
    else -> null
}

/** Phone with at least one download: offline screens offer the downloads page. */
@Composable
fun hasDownloads(app: LisekApp): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val all by app.offline.store.all.collectAsState()
    return com.lisekmovie.android.download.Offline.available(context) && all.isNotEmpty()
}
