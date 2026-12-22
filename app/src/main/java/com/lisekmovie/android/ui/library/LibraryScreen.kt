@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lisekmovie.android.ui.library

import android.content.Context
import android.widget.Toast
import androidx.core.content.edit
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.lisekmovie.android.data.LibraryRow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.LibrarySort
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.PosterCard
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.LisekTextField

data class LibraryState(
    val library: Library? = null,
    val libraries: List<Library> = emptyList(),
    val items: List<MediaItem> = emptyList(),
    val sort: LibrarySort = LibrarySort.TitleAsc,
    /** Letters that have titles ("A".."Z", "#"), for the picker. */
    val letters: List<String> = emptyList(),
    val letter: String? = null,
    val query: String = "",
    val page: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val error: Throwable? = null,
    /** Rows above the grid (web library page); a row that failed or is empty is left out. */
    val rows: Map<LibraryRow, List<MediaItem>> = emptyMap(),
    val shuffling: Boolean = false,
)

/** One library's grid (`GET /api/libraries/{id}/items`), loaded page by page. */
class LibraryViewModel(private val app: LisekApp, private val libraryId: String) : ViewModel() {
    private val mutable = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> get() = mutable
    private var job: Job? = null
    private var lettersJob: Job? = null
    private val seenIds = HashSet<String>()

    init {
        viewModelScope.launch {
            runCatching { app.api.libraries().filter { it.isShown } }
                .onSuccess { list -> mutable.value = mutable.value.copy(libraries = list) }
        }
        loadLetters()
        loadMore()
        LibraryRow.entries.forEach { row ->
            viewModelScope.launch {
                runCatching { app.api.libraryRow(libraryId, row) }.onSuccess { items ->
                    if (items.isNotEmpty()) mutable.value = mutable.value.copy(rows = mutable.value.rows + (row to items))
                }
            }
        }
    }

    /** Web "Losuj": a random film or episode; [onPick] gets its id, [onEmpty] when there is nothing. */
    fun shuffle(preferUnwatched: Boolean, onPick: (String) -> Unit, onFail: (empty: Boolean) -> Unit) {
        if (mutable.value.shuffling) return
        mutable.value = mutable.value.copy(shuffling = true)
        viewModelScope.launch {
            val result = runCatching { app.api.randomPick(libraryId, preferUnwatched) }
            mutable.value = mutable.value.copy(shuffling = false)
            result.fold(
                onSuccess = { pick -> if (pick == null) onFail(true) else onPick(pick.itemId) },
                onFailure = { e -> if (e is CancellationException) throw e else onFail(false) },
            )
        }
    }

    private fun loadLetters() {
        val sort = mutable.value.sort
        lettersJob?.cancel()
        lettersJob = viewModelScope.launch {
            runCatching { app.api.letters(libraryId, sort).letters.map { it.letter } }
                .onSuccess { list -> if (mutable.value.sort == sort) mutable.value = mutable.value.copy(letters = list) }
        }
    }

    fun setSort(sort: LibrarySort) {
        if (sort == mutable.value.sort) return
        restart { it.copy(sort = sort) }
        loadLetters()
    }

    /** Only titles starting with [letter]; null shows all. */
    fun setLetter(letter: String?) {
        if (letter == mutable.value.letter) return
        restart { it.copy(letter = letter) }
    }

    /** Title filter (q); the screen calls it after a short pause in typing. */
    fun setQuery(query: String) {
        if (query.trim() == mutable.value.query) return
        restart { it.copy(query = query.trim()) }
    }

    private fun restart(change: (LibraryState) -> LibraryState) {
        job?.cancel()
        seenIds.clear()
        mutable.value = change(mutable.value).copy(items = emptyList(), page = 0, hasMore = true, loading = false, error = null)
        loadMore()
    }

    fun loadMore() {
        val s = mutable.value
        if (s.loading || !s.hasMore) return
        mutable.value = s.copy(loading = true, error = null)
        job = viewModelScope.launch {
            try {
                val page = app.api.libraryItems(libraryId, s.page + 1, PAGE_SIZE, s.sort, s.letter, s.query.takeIf { it.length >= 2 })
                val now = mutable.value
                mutable.value = now.copy(
                    library = page.library.takeIf { it.id.isNotEmpty() } ?: now.library,
                    // A title added or removed meanwhile shifts the pages: no item twice (grid keys must be unique).
                    items = now.items + page.items.filter { seenIds.add(it.id) },
                    page = s.page + 1,
                    hasMore = page.hasMore && page.items.isNotEmpty(),
                    loading = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = mutable.value.copy(loading = false, error = e)
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 60
    }
}

@Composable
fun LibraryScreen(app: LisekApp, libraryId: String, nav: Nav) {
    val vm: LibraryViewModel = viewModel(key = "library-$libraryId") { LibraryViewModel(app, libraryId) }
    val state by vm.state.collectAsState()
    val dimens = LocalDimens.current
    val grid = rememberLazyGridState()
    // Coming back from details puts the D-pad focus on the poster that was opened.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val openedFocus = remember { FocusRequester() }
    val openedShown = remember(state.items, opened) {
        opened != null && state.items.any { it.id == opened }
    }
    LaunchedEffect(openedShown) {
        if (openedShown) runCatching { openedFocus.requestFocus() }
    }

    // Load the next page when the last row comes into view.
    val nearEnd by remember {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= grid.layoutInfo.totalItemsCount - 8
        }
    }
    LaunchedEffect(nearEnd, state.items.size) { if (nearEnd) vm.loadMore() }

    // Title filter: asks the server after a pause in typing, from 2 characters on.
    var filter by rememberSaveable { mutableStateOf(state.query) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(filter) {
        val q = filter.trim()
        if (q.length == 1) return@LaunchedEffect
        delay(350)
        vm.setQuery(q)
    }

    val context = LocalContext.current
    val shufflePrefs = remember { context.getSharedPreferences(SHUFFLE_PREFS, Context.MODE_PRIVATE) }
    var preferUnwatched by remember { mutableStateOf(shufflePrefs.getBoolean(SHUFFLE_KEY, true)) }

    Column(Modifier.fillMaxSize().background(Tokens.Base)) {
        TopBar(state.libraries, libraryId, nav)
        val error = state.error
        if (state.items.isEmpty() && error != null) {
            ErrorState(stringResource(errorMessage(error)), { vm.loadMore() })
            return@Column
        }
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(dimens.posterWidth),
            contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        state.library?.name.orEmpty(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Tokens.TextPrimary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LisekButton(
                            stringResource(R.string.shuffle),
                            onClick = {
                                vm.shuffle(
                                    preferUnwatched,
                                    onPick = { nav.play(it, false) },
                                    onFail = { empty ->
                                        Toast.makeText(context, if (empty) R.string.shuffle_empty else R.string.shuffle_failed, Toast.LENGTH_LONG).show()
                                    },
                                )
                            },
                            enabled = !state.shuffling,
                            icon = R.drawable.ic_shuffle,
                        )
                        ChoiceChip(
                            stringResource(R.string.shuffle_unwatched),
                            preferUnwatched,
                            {
                                preferUnwatched = !preferUnwatched
                                shufflePrefs.edit { putBoolean(SHUFFLE_KEY, preferUnwatched) }
                            },
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                    LibraryRows(app, state.rows, nav)
                    Text(
                        stringResource(R.string.alpha_all),
                        style = MaterialTheme.typography.titleMedium,
                        color = Tokens.TextPrimary,
                        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SortChip(R.string.sort_title_asc, LibrarySort.TitleAsc, state.sort, vm::setSort)
                        SortChip(R.string.sort_title_desc, LibrarySort.TitleDesc, state.sort, vm::setSort)
                        SortChip(R.string.sort_recent, LibrarySort.Recent, state.sort, vm::setSort)
                    }
                    LisekTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = stringResource(R.string.library_filter),
                        imeAction = ImeAction.Done,
                        onDone = { focusManager.clearFocus() },
                        modifier = Modifier.padding(top = 12.dp).widthIn(max = 480.dp).fillMaxWidth(),
                    )
                    if (state.letters.size > 1) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                        ) {
                            item { ChoiceChip(stringResource(R.string.alpha_all), state.letter == null, { vm.setLetter(null) }) }
                            lazyItems(state.letters) { letter -> ChoiceChip(letter, letter == state.letter, { vm.setLetter(letter) }) }
                        }
                    }
                }
            }
            items(state.items, key = { it.id }) { item ->
                PosterCard(
                    imageUrl = app.api.absolute(item.posterUrl),
                    title = item.title,
                    subtitle = item.year?.toString(),
                    onClick = {
                        opened = item.id
                        nav.details(item.id)
                    },
                    modifier = if (item.id == opened) Modifier.focusRequester(openedFocus) else Modifier,
                    width = null, // fills the grid cell
                    itemId = item.id,
                )
            }
            if (state.loading) {
                item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(24.dp)) { Loading() } }
            }
            if (!state.loading && state.items.isEmpty() && state.error == null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(if (state.letter != null || state.query.length >= 2) R.string.list_empty else R.string.empty_library), color = Tokens.TextMuted, modifier = Modifier.padding(24.dp))
                }
            }
        }
    }
}

private const val SHUFFLE_PREFS = "lisek_player"
private const val SHUFFLE_KEY = "shuffle_unwatched"

/** Recently added, collections, recommended and popular, in the web page's order. */
@Composable
private fun LibraryRows(app: LisekApp, rows: Map<LibraryRow, List<MediaItem>>, nav: Nav) {
    val dimens = LocalDimens.current
    LibraryRow.entries.forEach { row ->
        val items = rows[row] ?: return@forEach
        Text(
            stringResource(
                when (row) {
                    LibraryRow.Recent -> R.string.row_recently_added
                    LibraryRow.Collections -> R.string.row_collections
                    LibraryRow.Recommended -> R.string.row_recommended
                    LibraryRow.Popular -> R.string.row_popular
                },
            ),
            style = MaterialTheme.typography.titleMedium,
            color = Tokens.TextPrimary,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp)) {
            lazyItems(items, key = { it.id }) { item ->
                LandscapeCard(
                    imageUrl = app.api.absolute(item.backdropUrl.ifBlank { item.posterUrl }),
                    title = item.title,
                    caption = item.year?.toString(),
                    progress = null,
                    onClick = { if (item.isCollection) nav.collection(item.id) else nav.details(item.id) },
                    itemId = item.id,
                )
            }
        }
    }
}

@Composable
private fun SortChip(label: Int, value: LibrarySort, selected: LibrarySort, onSelect: (LibrarySort) -> Unit) {
    LisekButton(stringResource(label), onClick = { onSelect(value) }, primary = value == selected)
}
