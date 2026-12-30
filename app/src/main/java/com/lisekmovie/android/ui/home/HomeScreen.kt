package com.lisekmovie.android.ui.home

import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Audiobook
import com.lisekmovie.android.data.Ebook
import com.lisekmovie.android.data.FileMark
import com.lisekmovie.android.data.HomeFeed
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.data.WatchState
import com.lisekmovie.android.tv.TvHome
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.books.BookCard
import com.lisekmovie.android.ui.books.EbookCard
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.LocalFileMarks
import com.lisekmovie.android.ui.components.LocalFocusMemory
import com.lisekmovie.android.ui.components.MediaRow
import com.lisekmovie.android.ui.components.NavKey
import com.lisekmovie.android.ui.components.Top10Card
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.components.bleedTop
import com.lisekmovie.android.ui.components.showWhole
import com.lisekmovie.android.ui.components.statusBarHeight
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    /** The server's web panel, for administrators. */
    val adminPanel: () -> Unit = {},
    /** Plays an item in the room [code], from [position] seconds. */
    val watchTogether: (itemId: String, code: String, position: Double) -> Unit = { _, _, _ -> },
)

/** Home: hero, continue watching, Top 10 and the server's rows (`GET /api/home`). */
@Composable
fun HomeScreen(app: LisekApp, nav: Nav, resumeTick: Int) {
    val load = rememberLoad("home", resumeTick) {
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
    val marks = LocalFileMarks.current
    val dimens = LocalDimens.current
    val listState = rememberLazyListState()
    val heroFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val returnToInfo = rememberSaveable { mutableStateOf(false) }
    val memory = LocalFocusMemory.current
    LaunchedEffect(Unit) {
        // Back from a card's page: that card takes the focus, where the page was left.
        if (!returnToInfo.value && memory?.wanted != null) return@LaunchedEffect
        memory?.forget()
        val target = if (dimens.isTv && returnToInfo.value) infoFocus else heroFocus
        runCatching { target.requestFocus() }
        returnToInfo.value = false
        // Focusing Play may scroll the page a little; it should open at its top.
        delay(300)
        if (listState.firstVisibleItemIndex == 0) listState.scrollToItem(0)
    }
    // TV: Back far down the page goes to its top first; from there it closes the app.
    val scope = rememberCoroutineScope()
    var onHero by remember { mutableStateOf(false) }
    val below by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || (listState.firstVisibleItemScrollOffset > 0 && !onHero) }
    }
    BackHandler(enabled = dimens.isTv && below) {
        scope.launch {
            listState.scrollToItem(0)
            withFrameNanos { }
            runCatching { heroFocus.requestFocus() }
        }
    }
    // A film that was just watched moves to the front of "Continue watching": the row follows it.
    val continueRow = rememberLazyListState()
    val newest = data.continueWatching.firstOrNull()?.id
    var newestSeen by rememberSaveable { mutableStateOf(newest) }
    LaunchedEffect(newest) {
        if (newest != newestSeen) {
            newestSeen = newest
            continueRow.scrollToItem(0)
        }
    }
    val slides = remember(data.feed) { heroItems(data.feed) }
    fun open(item: MediaItem) = nav.details(item.id)
    val rows = remember(data.feed) {
        fun clean(items: List<MediaItem>) = items.filterNot { it.isCollection }
        listOf(
            R.string.row_recently_added to clean(data.feed.recentlyAdded),
            R.string.row_top10 to clean(data.feed.top10),
            R.string.row_recommended to clean(data.feed.recommended),
            R.string.row_popular to clean(data.feed.popular),
        )
    }

    val top = statusBarHeight()
    val topBar = @Composable { modifier: Modifier -> TopBar(data.libraries, NavKey.HOME, nav, modifier = modifier) }
    Box(Modifier.fillMaxSize().bleedTop(top)) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(dimens.rowGap / 2)) {
            item(key = "hero") {
                if (slides.isEmpty()) {
                    if (dimens.isTv) topBar(Modifier) else Spacer(Modifier.height(top + 56.dp))
                } else {
                    Box(Modifier.showWhole().onFocusChanged { onHero = it.hasFocus }) {
                        Hero(
                            app = app,
                            slides = slides,
                            playFocus = heroFocus,
                            infoFocus = infoFocus,
                            statusBar = top,
                            onPlay = { if (it.isSeries || marks.of(it.id) == FileMark.Missing) nav.details(it.id) else nav.play(it.id, false) },
                            onInfo = {
                                returnToInfo.value = dimens.isTv
                                nav.details(it.id)
                            },
                        )
                        // TV: the bar scrolls away with the hero, so the D-pad never moves under it.
                        if (dimens.isTv) topBar(Modifier)
                    }
                }
            }
            if (data.continueWatching.isNotEmpty()) {
                item {
                    MediaRow(stringResource(R.string.row_continue), continueRow) {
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
                                onClick = { if (marks.of(entry.id) == FileMark.Missing) nav.details(entry.id) else nav.play(entry.id, false) },
                                itemId = entry.id,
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
            for ((title, rowItems) in rows) {
                if (rowItems.isEmpty()) continue
                item(key = title) {
                    MediaRow(stringResource(title)) {
                        if (title == R.string.row_top10) {
                            itemsIndexed(rowItems, key = { _, it -> it.id }) { index, item ->
                                Top10Card(index + 1, app.api.absolute(item.posterUrl), item.title, item.id) { open(item) }
                            }
                        } else items(rowItems, key = { it.id }) { item ->
                            LandscapeCard(
                                imageUrl = app.api.absolute(item.backdropUrl.ifBlank { item.posterUrl }),
                                title = item.title,
                                caption = null,
                                progress = null,
                                badge = badgeLabel(item.badge),
                                onClick = { open(item) },
                                itemId = item.id,
                            )
                        }
                    }
                }
            }
            if (slides.isEmpty() && rows.all { it.second.isEmpty() }) {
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
        // Touch screens: the bar stays, see-through over the hero and darker once the page scrolls.
        if (!dimens.isTv) {
            val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 80 } }
            val shade by animateFloatAsState(if (scrolled) 0.9f else 0f, label = "topBar")
            topBar(Modifier.drawBehind { drawRect(Color.Black, alpha = shade) }.padding(top = top))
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
