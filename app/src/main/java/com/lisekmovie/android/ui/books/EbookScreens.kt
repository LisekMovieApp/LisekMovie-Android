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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
import com.lisekmovie.android.data.Ebook
import com.lisekmovie.android.data.EbookDetail
import com.lisekmovie.android.data.EbookFile
import com.lisekmovie.android.data.EbookFilter
import com.lisekmovie.android.data.EbookProgressRequest
import com.lisekmovie.android.data.EbookSort
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.ReaderKind
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.music.Cover
import com.lisekmovie.android.ui.reader.openExternally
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
import java.util.Locale

// E-book library pages (web EbooksView, desktop apps/desktop/src/books.rs): a cover grid
// with filters and sorting, and a book page with its formats. Reading opens the reader
// (EPUB, FB2/HTML, TXT, comics); PDF and other files go to the system's viewer.

data class EbooksState(
    val libraries: List<Library> = emptyList(),
    val query: String = "",
    val filter: EbookFilter = EbookFilter.All,
    val sort: EbookSort = EbookSort.Title,
    val books: List<Ebook> = emptyList(),
    val loading: Boolean = true,
    val error: Throwable? = null,
)

class EbooksViewModel(private val app: LisekApp, private val libraryId: String) : ViewModel() {
    private val mutable = MutableStateFlow(EbooksState())
    val state: StateFlow<EbooksState> get() = mutable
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

    fun setFilter(filter: EbookFilter) {
        mutable.value = mutable.value.copy(filter = filter)
        reload()
    }

    fun setSort(sort: EbookSort) {
        mutable.value = mutable.value.copy(sort = sort)
        reload()
    }

    fun reload(silent: Boolean = false) {
        job?.cancel()
        val s = mutable.value
        if (!silent) mutable.value = s.copy(loading = true, error = null)
        job = viewModelScope.launch {
            try {
                val books = app.api.ebooks(libraryId, s.query.takeIf { it.length >= 2 }, s.filter.value, s.sort.value)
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
fun EbookLibraryScreen(app: LisekApp, libraryId: String, nav: Nav, resumeTick: Int) {
    val vm: EbooksViewModel = viewModel(key = "ebooks-$libraryId") { EbooksViewModel(app, libraryId) }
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
            columns = GridCells.Adaptive(dimens.posterWidth),
            contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(library?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium, color = Tokens.TextPrimary, modifier = Modifier.padding(top = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(EbookFilter.entries) { f -> ChoiceChip(stringResource(f.label), f == state.filter, { vm.setFilter(f) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.books_sort), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(EbookSort.entries) { s -> ChoiceChip(stringResource(s.label), s == state.sort, { vm.setSort(s) }) }
                        }
                    }
                    LisekTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = stringResource(R.string.ebooks_search),
                        imeAction = ImeAction.Done,
                        onDone = { focusManager.clearFocus() },
                        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                    )
                }
            }
            items(state.books, key = { it.id }) { book -> EbookCard(app, book, { nav.ebook(book.id) }, width = null) }
            val error = state.error
            when {
                state.loading && state.books.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().height(96.dp)) { Loading() } }
                error != null -> item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(stringResource(errorMessage(error)), { vm.reload() }, Modifier.height(200.dp)) }
                state.books.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    val filtered = state.query.isNotEmpty() || state.filter != EbookFilter.All
                    Text(stringResource(if (filtered) R.string.books_no_results else R.string.ebooks_empty), color = Tokens.TextMuted, modifier = Modifier.padding(24.dp))
                }
            }
        }
    }
}

private val EbookFilter.label: Int
    get() = when (this) {
        EbookFilter.All -> R.string.books_filter_all
        EbookFilter.InProgress -> R.string.books_filter_in_progress
        EbookFilter.Unread -> R.string.ebooks_filter_unread
        EbookFilter.Finished -> R.string.ebooks_filter_read
    }

private val EbookSort.label: Int
    get() = when (this) {
        EbookSort.Title -> R.string.books_sort_title
        EbookSort.Author -> R.string.books_sort_author
        EbookSort.Series -> R.string.books_sort_series
        EbookSort.Recent -> R.string.books_sort_recent
        EbookSort.Read -> R.string.ebooks_sort_read
    }

/** A 2:3 cover with the reading progress, the title and the author. */
@Composable
fun EbookCard(app: LisekApp, book: Ebook, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp? = LocalDimens.current.posterWidth) {
    Column(if (width != null) modifier.width(width) else modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).focusCard(onClick)) {
            Cover(book.coverPath?.let(app.api::absolute), book.title, Modifier.fillMaxSize(), icon = R.drawable.ic_book)
            if (book.progress > 0f) ProgressLine(book.progress, Modifier.align(Alignment.BottomStart).height(4.dp))
        }
        Text(book.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        book.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

// ---- book page -----------------------------------------------------------------

@Composable
fun EbookScreen(app: LisekApp, bookId: String, nav: Nav, resumeTick: Int) {
    val load = rememberLoad("ebook-$bookId") { app.api.ebook(bookId) }
    LaunchedEffect(resumeTick) { if (resumeTick > 0) load.reload(silent = true) }
    // Back from the reader: show the new place.
    var seen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (seen) {
            delay(800) // the reader saves the place as it closes
            load.reload(silent = true)
        }
        seen = true
    }
    val state by load.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(errorMessage(s.error)), { load.reload() })
            is Load.Ok -> EbookPage(app, s.value, nav, reload = { load.reload(silent = true) })
        }
    }
}

@Composable
private fun EbookPage(app: LisekApp, detail: EbookDetail, nav: Nav, reload: () -> Unit) {
    val dimens = LocalDimens.current
    val book = detail.book
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val failed = stringResource(R.string.music_action_failed)
    val focus = remember { FocusRequester() }
    FocusSoon(focus)
    var opening by remember { mutableStateOf(false) }

    fun open(file: EbookFile) {
        // DJVU converts to PDF, which the system's viewer shows.
        val djvu = file.kind == ReaderKind.Converted && file.format.equals("djvu", ignoreCase = true)
        if (file.kind == ReaderKind.External || djvu) {
            if (opening) return
            opening = true
            scope.launch {
                if (djvu) openExternally(context, app, file, file.convertedPath, "application/pdf") else openExternally(context, app, file)
                opening = false
            }
        } else {
            nav.read(book.id, file.id)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(1),
        contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
                Cover(
                    book.coverPath?.let(app.api::absolute),
                    book.title,
                    Modifier.width(if (dimens.isTv) 180.dp else 120.dp).aspectRatio(2f / 3f).clip(Tokens.RadiusMd),
                    icon = R.drawable.ic_book,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.ebooks_ebook).uppercase(), style = MaterialTheme.typography.labelLarge, color = Tokens.Gold)
                    Text(book.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Tokens.TextPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    book.author?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = Tokens.TextBody) }
                    val facts = listOfNotNull(
                        book.series?.let { s -> book.seriesIndex?.let { "$s #${if (it % 1.0 == 0.0) it.toInt() else it}" } ?: s },
                        book.year?.toString(),
                        book.publisher,
                        book.formats.joinToString(", ") { it.uppercase(Locale.ROOT) }.takeIf { it.isNotEmpty() },
                    )
                    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
                }
            }
        }
        if (book.progress > 0f) {
            item {
                Column(Modifier.widthIn(max = 560.dp).padding(top = 8.dp)) {
                    ProgressLine(book.progress, Modifier.height(4.dp).clip(Tokens.RadiusSm))
                    Text(
                        stringResource(R.string.ebooks_percent, (book.progress * 100).toInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = Tokens.TextMuted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                val main = detail.preferredFile()
                if (main == null) {
                    Text(stringResource(R.string.books_no_files), color = Tokens.TextMuted)
                } else {
                    LisekButton(
                        stringResource(if (book.inProgress) R.string.ebooks_continue else R.string.ebooks_read),
                        onClick = { open(main) },
                        icon = R.drawable.ic_book,
                        enabled = !opening,
                        modifier = Modifier.focusRequester(focus),
                    )
                }
                LisekButton(
                    stringResource(if (book.finished) R.string.ebooks_mark_unread else R.string.ebooks_mark_read),
                    onClick = {
                        scope.launch {
                            val progress = EbookProgressRequest(
                                fileId = detail.progress?.fileId,
                                locator = detail.progress?.locator.orEmpty(),
                                fraction = if (book.finished) 0f else 1f,
                                finished = !book.finished,
                            )
                            runCatching { app.api.ebookProgress(book.id, progress) }
                                .onSuccess { reload() }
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
        if (detail.files.size > 1 || detail.files.any { it.kind == ReaderKind.External }) {
            item { SectionTitle(stringResource(R.string.ebooks_formats)) }
            items(detail.files, key = { it.id }) { file ->
                PlaceRow(
                    file.format.uppercase(Locale.ROOT) + " · " + stringResource(file.kind.label),
                    file.fileSize?.let(::formatSize).orEmpty(),
                    current = file.id == detail.progress?.fileId,
                    enabled = !opening,
                ) { open(file) }
            }
        }
    }
}

private val ReaderKind.label: Int
    get() = when (this) {
        ReaderKind.Epub, ReaderKind.Html, ReaderKind.Text -> R.string.ebooks_open_reader
        ReaderKind.Comic -> R.string.ebooks_open_comic
        ReaderKind.Converted -> R.string.ebooks_open_converted
        ReaderKind.External -> R.string.ebooks_open_external
    }

/** Bytes as "1,2 MB". */
fun formatSize(bytes: Long): String {
    if (bytes <= 0) return ""
    val units = listOf("B", "KB", "MB", "GB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.size - 1) {
        v /= 1024
        i++
    }
    return if (i == 0) "${v.toInt()} ${units[i]}" else String.format(Locale.getDefault(), "%.1f %s", v, units[i])
}
