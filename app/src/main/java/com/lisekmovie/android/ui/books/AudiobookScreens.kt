package com.lisekmovie.android.ui.books

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Audiobook
import com.lisekmovie.android.data.AudiobookDetail
import com.lisekmovie.android.data.AudiobookProgress
import com.lisekmovie.android.data.BookFilter
import com.lisekmovie.android.data.BookSort
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.formatDuration
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.music.Cover
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.settings.FocusSoon
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// Audiobook library pages (desktop apps/desktop/src/books.rs): a cover grid with filters and
// sorting, and a book page with chapters and bookmarks. Listening goes to the app's
// BookPlayer, so a book keeps playing while the user browses elsewhere.

data class AudiobooksState(
    val libraries: List<Library> = emptyList(),
    val query: String = "",
    val filter: BookFilter = BookFilter.All,
    val sort: BookSort = BookSort.Title,
    val books: List<Audiobook> = emptyList(),
    val loading: Boolean = true,
    val error: Throwable? = null,
)

class AudiobooksViewModel(private val app: LisekApp, private val libraryId: String) : ViewModel() {
    private val mutable = MutableStateFlow(AudiobooksState())
    val state: StateFlow<AudiobooksState> get() = mutable
    private var job: Job? = null

    init {
        viewModelScope.launch {
            runCatching { app.api.libraries().filter { it.isShown } }
                .onSuccess { mutable.value = mutable.value.copy(libraries = it) }
        }
        reload()
    }

    fun setQuery(query: String) {
        if (query.trim() == mutable.value.query) return
        mutable.value = mutable.value.copy(query = query.trim())
        reload()
    }

    fun setFilter(filter: BookFilter) {
        mutable.value = mutable.value.copy(filter = filter)
        reload()
    }

    fun setSort(sort: BookSort) {
        mutable.value = mutable.value.copy(sort = sort)
        reload()
    }

    /** Reloads the list; [silent] keeps the old one shown meanwhile (back from listening). */
    fun reload(silent: Boolean = false) {
        job?.cancel()
        val s = mutable.value
        if (!silent) mutable.value = s.copy(loading = true, error = null)
        job = viewModelScope.launch {
            try {
                val books = app.api.audiobooks(libraryId, s.query.takeIf { it.length >= 2 }, s.filter.value, s.sort.value)
                mutable.value = mutable.value.copy(books = books, loading = false, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = mutable.value.copy(loading = false, error = e)
            }
        }
    }
}

@Composable
fun AudiobookLibraryScreen(app: LisekApp, libraryId: String, nav: Nav, resumeTick: Int) {
    val vm: AudiobooksViewModel = viewModel(key = "audiobooks-$libraryId") { AudiobooksViewModel(app, libraryId) }
    val state by vm.state.collectAsState()
    val dimens = LocalDimens.current
    val library = state.libraries.firstOrNull { it.id == libraryId }
    LaunchedEffect(resumeTick) { if (resumeTick > 0) vm.reload(silent = true) }

    var filter by rememberSaveable { mutableStateOf(state.query) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(filter) {
        val q = filter.trim()
        if (q.length == 1) return@LaunchedEffect
        delay(350)
        vm.setQuery(q)
    }

    Column(Modifier.fillMaxSize().background(Tokens.Base)) {
        TopBar(state.libraries, libraryId, nav)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(dimens.posterWidth + 16.dp),
            contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            fullLine {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(library?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium, color = Tokens.TextPrimary, modifier = Modifier.padding(top = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(BookFilter.entries) { f -> ChoiceChip(stringResource(f.label), f == state.filter, { vm.setFilter(f) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.books_sort), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(BookSort.entries) { s -> ChoiceChip(stringResource(s.label), s == state.sort, { vm.setSort(s) }) }
                        }
                    }
                    LisekTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = stringResource(R.string.books_search_audio),
                        imeAction = ImeAction.Done,
                        onDone = { focusManager.clearFocus() },
                        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                    )
                }
            }
            items(state.books, key = { it.id }) { book -> BookCard(app, book, { nav.audiobook(book.id) }, width = null) }
            val error = state.error
            when {
                state.loading && state.books.isEmpty() -> fullLine { Box(Modifier.fillMaxWidth().height(96.dp)) { Loading() } }
                error != null -> fullLine { ErrorState(stringResource(errorMessage(error)), { vm.reload() }, Modifier.height(200.dp)) }
                state.books.isEmpty() -> fullLine {
                    val filtered = state.query.isNotEmpty() || state.filter != BookFilter.All
                    Text(stringResource(if (filtered) R.string.books_no_results else R.string.books_empty_audio), color = Tokens.TextMuted, modifier = Modifier.padding(24.dp))
                }
            }
        }
    }
}

private val BookFilter.label: Int
    get() = when (this) {
        BookFilter.All -> R.string.books_filter_all
        BookFilter.InProgress -> R.string.books_filter_in_progress
        BookFilter.Unheard -> R.string.books_filter_unheard
        BookFilter.Finished -> R.string.books_filter_heard
    }

private val BookSort.label: Int
    get() = when (this) {
        BookSort.Title -> R.string.books_sort_title
        BookSort.Author -> R.string.books_sort_author
        BookSort.Series -> R.string.books_sort_series
        BookSort.Recent -> R.string.books_sort_recent
        BookSort.Listened -> R.string.books_sort_listened
    }

private fun LazyGridScope.fullLine(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** Square cover with the progress under it, the title and the author. */
@Composable
fun BookCard(app: LisekApp, book: Audiobook, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp? = LocalDimens.current.posterWidth + 16.dp) {
    Column(if (width != null) modifier.width(width) else modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).focusCard(onClick)) {
            Cover(book.coverPath?.let(app.api::absolute), book.title, Modifier.fillMaxSize(), icon = R.drawable.ic_headphones)
            if (book.fraction > 0f) ProgressLine(book.fraction, Modifier.align(Alignment.BottomStart).height(4.dp))
        }
        Text(book.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        book.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

// ---- book page -----------------------------------------------------------------

@Composable
fun AudiobookScreen(app: LisekApp, bookId: String, nav: Nav, resumeTick: Int) {
    val load = rememberLoad("audiobook-$bookId") { app.api.audiobook(bookId) }
    LaunchedEffect(resumeTick) { if (resumeTick > 0) load.reload(silent = true) }
    val state by load.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(errorMessage(s.error)), { load.reload() })
            is Load.Ok -> BookPage(app, s.value, nav, reload = { load.reload(silent = true) })
        }
    }
}

@Composable
private fun BookPage(app: LisekApp, loaded: AudiobookDetail, nav: Nav, reload: () -> Unit) {
    val dimens = LocalDimens.current
    val playing by app.book.state.collectAsState()
    // While this book is in the player, its live chapters, bookmarks and place are shown.
    val live = playing.detail?.takeIf { it.book.id == loaded.book.id }
    val detail = live ?: loaded
    val book = detail.book
    val position = if (live != null) playing.position else book.positionSeconds ?: 0.0
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val failed = stringResource(R.string.music_action_failed)
    val focus = remember { FocusRequester() }
    FocusSoon(focus)

    fun listen(at: Double) {
        if (live != null) app.book.seekTo(at).also { if (!playing.playing) app.book.togglePause() } else app.book.start(loaded, at)
        nav.nowPlaying()
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(1),
        contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
                Cover(book.coverPath?.let(app.api::absolute), book.title, Modifier.size(if (dimens.isTv) 200.dp else 128.dp).clip(Tokens.RadiusMd), icon = R.drawable.ic_headphones)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.books_audiobook).uppercase(), style = MaterialTheme.typography.labelLarge, color = Tokens.Gold)
                    Text(book.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Tokens.TextPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    book.author?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = Tokens.TextBody) }
                    val facts = listOfNotNull(
                        book.narrator?.let { stringResource(R.string.books_narrator) + ": " + it },
                        book.series?.let { s -> book.seriesIndex?.let { "$s #${formatIndex(it)}" } ?: s },
                        book.year?.toString(),
                        detail.duration.takeIf { it > 0 }?.let(::formatDuration),
                    )
                    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
                }
            }
        }
        if (book.fraction > 0f || live != null) {
            item {
                val fraction = if (detail.duration > 0) (position / detail.duration).toFloat().coerceIn(0f, 1f) else book.fraction
                Column(Modifier.widthIn(max = 560.dp).padding(top = 8.dp)) {
                    ProgressLine(if (book.finished && live == null) 1f else fraction, Modifier.height(4.dp).clip(Tokens.RadiusSm))
                    Text(
                        formatDuration(position) + " / " + formatDuration(detail.duration),
                        style = MaterialTheme.typography.bodySmall,
                        color = Tokens.TextMuted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                if (detail.files.isEmpty()) {
                    Text(stringResource(R.string.books_no_files), color = Tokens.TextMuted)
                } else {
                    val resume = detail.resumeAt()
                    LisekButton(
                        stringResource(if (live != null || resume > 0) R.string.books_continue_listening else R.string.books_listen),
                        onClick = { if (live != null) { if (!playing.playing) app.book.togglePause(); nav.nowPlaying() } else listen(resume) },
                        icon = R.drawable.ic_play,
                        modifier = Modifier.focusRequester(focus),
                    )
                    if (resume > 0 || live != null) {
                        LisekButton(stringResource(R.string.books_from_start), onClick = { listen(0.0) }, primary = false, icon = R.drawable.ic_previous)
                    }
                }
                LisekButton(
                    stringResource(if (book.finished) R.string.books_unmark_heard else R.string.books_mark_heard),
                    onClick = {
                        scope.launch {
                            runCatching { app.api.audiobookProgress(book.id, AudiobookProgress.mark(!book.finished, detail.duration)) }
                                .onSuccess { if (live != null) app.book.close(); reload() }
                                .onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
                        }
                    },
                    primary = false,
                    icon = R.drawable.ic_check,
                )
            }
        }
        book.description?.takeIf { it.isNotBlank() }?.let {
            item { Text(it, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody, modifier = Modifier.widthIn(max = 720.dp)) }
        }
        item { SectionTitle(stringResource(R.string.books_chapters)) }
        if (detail.chapters.isEmpty()) {
            item { Text(stringResource(R.string.books_no_chapters), color = Tokens.TextMuted) }
        }
        val current = if (live != null) detail.chapterAt(position) else -1
        items(detail.chapters.size) { i ->
            val chapter = detail.chapters[i]
            PlaceRow(chapter.title.ifBlank { "${i + 1}" }, formatDuration(chapter.startSeconds), i == current, enabled = detail.files.isNotEmpty()) { listen(chapter.startSeconds) }
        }
        item { SectionTitle(stringResource(R.string.books_bookmarks)) }
        if (detail.bookmarks.isEmpty()) {
            item { Text(stringResource(R.string.books_no_bookmarks), color = Tokens.TextMuted) }
        }
        items(detail.bookmarks.size) { i ->
            val bookmark = detail.bookmarks[i]
            PlaceRow(bookmark.note?.takeIf { it.isNotBlank() } ?: formatDuration(bookmark.positionSeconds), formatDuration(bookmark.positionSeconds), false, enabled = detail.files.isNotEmpty()) {
                listen(bookmark.positionSeconds)
            }
        }
    }
}

private fun formatIndex(index: Double): String = if (index % 1.0 == 0.0) index.toInt().toString() else index.toString()

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

/** A chapter or bookmark: its title and time; the current one in gold. */
@Composable
internal fun PlaceRow(title: String, time: String, current: Boolean, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            (if (enabled) Modifier.focusCard(onClick, focusScale = 1f) else Modifier)
                .weight(1f)
                .background(if (current) Tokens.White10 else Tokens.Base)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (current) Tokens.Gold else Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(time, style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle)
        }
        trailing?.invoke()
    }
}

/** Removes a bookmark, with a short message when it fails. */
@Composable
internal fun DeleteBookmarkButton(app: LisekApp, bookmark: com.lisekmovie.android.data.Bookmark) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val failed = stringResource(R.string.music_action_failed)
    IconAction(R.drawable.ic_close, stringResource(R.string.books_delete_bookmark), {
        scope.launch { runCatching { app.book.deleteBookmark(bookmark) }.onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() } }
    })
}
