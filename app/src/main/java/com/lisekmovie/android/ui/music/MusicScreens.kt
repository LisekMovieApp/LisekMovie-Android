package com.lisekmovie.android.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Album
import com.lisekmovie.android.data.Artist
import com.lisekmovie.android.data.Genre
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.MusicTab
import com.lisekmovie.android.data.Playlist
import com.lisekmovie.android.data.Track
import com.lisekmovie.android.data.formatDuration
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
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

// Music library pages (desktop apps/desktop/src/music.rs): albums, artists, tracks,
// playlists and liked tracks of one music library, with album, artist and playlist pages.
// Pages only browse; playing goes to the app's AudioPlayer, so music keeps playing while
// the user browses elsewhere (or leaves the app).

data class MusicState(
    val libraries: List<Library> = emptyList(),
    val tab: MusicTab = MusicTab.Albums,
    /** Only albums and tracks of this genre; null shows all. */
    val genre: String? = null,
    val query: String = "",
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val genres: List<Genre> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val liked: List<Track> = emptyList(),
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    val error: Throwable? = null,
)

/** One music library: the list of the selected tab (tracks page by page). */
class MusicViewModel(private val app: LisekApp, private val libraryId: String) : ViewModel() {
    private val mutable = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> get() = mutable
    private var job: Job? = null

    init {
        viewModelScope.launch {
            runCatching { app.api.libraries().filter { it.isShown } }
                .onSuccess { mutable.value = mutable.value.copy(libraries = it) }
        }
        loadMore()
    }

    fun setTab(tab: MusicTab) {
        if (tab == mutable.value.tab) return
        restart { it.copy(tab = tab) }
    }

    fun setQuery(query: String) {
        if (query.trim() == mutable.value.query) return
        restart { it.copy(query = query.trim()) }
    }

    /** Albums and tracks of one genre (null: all), starting with its albums as in the web panel. */
    fun setGenre(genre: String?) {
        if (genre == mutable.value.genre) return
        restart { it.copy(genre = genre, tab = if (genre != null) MusicTab.Albums else it.tab, query = if (genre != null) "" else it.query) }
    }

    fun reload() = restart { it }

    private fun restart(change: (MusicState) -> MusicState) {
        job?.cancel()
        mutable.value = change(mutable.value).copy(
            albums = emptyList(), artists = emptyList(), tracks = emptyList(),
            genres = emptyList(), playlists = emptyList(), liked = emptyList(),
            hasMore = true, loading = false, error = null,
        )
        loadMore()
    }

    fun loadMore() {
        val s = mutable.value
        if (s.loading || !s.hasMore) return
        mutable.value = s.copy(loading = true, error = null)
        val q = s.query.takeIf { it.length >= 2 }
        job = viewModelScope.launch {
            try {
                // Applied to the state as it is when the answer comes (the library list may
                // have arrived meanwhile).
                val apply: (MusicState) -> MusicState = when (s.tab) {
                    MusicTab.Albums -> app.api.musicAlbums(libraryId, q, s.genre).let { { st: MusicState -> st.copy(albums = it, hasMore = false) } }
                    MusicTab.Artists -> app.api.musicArtists(libraryId, q).let { { st: MusicState -> st.copy(artists = it, hasMore = false) } }
                    MusicTab.Tracks -> app.api.musicTracks(libraryId, q, s.genre, PAGE, s.tracks.size).let { { st: MusicState -> st.copy(tracks = st.tracks + it, hasMore = it.size >= PAGE) } }
                    MusicTab.Genres -> app.api.musicGenres(libraryId).filter { it.name.contains(s.query, ignoreCase = true) }
                        .let { { st: MusicState -> st.copy(genres = it, hasMore = false) } }
                    // Playlists and liked tracks belong to the account: one list, filtered here.
                    MusicTab.Playlists -> app.api.playlists().filter { it.name.contains(s.query, ignoreCase = true) }
                        .let { { st: MusicState -> st.copy(playlists = it, hasMore = false) } }
                    MusicTab.Liked -> app.api.likedTracks().filter {
                        (it.libraryId.isEmpty() || it.libraryId == libraryId) &&
                            (s.query.isEmpty() || it.title.contains(s.query, true) || it.artist.contains(s.query, true) || it.album.contains(s.query, true))
                    }.let { { st: MusicState -> st.copy(liked = it, hasMore = false) } }
                }
                mutable.value = apply(mutable.value).copy(loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = mutable.value.copy(loading = false, error = e)
            }
        }
    }

    private companion object {
        const val PAGE = 100
    }
}

@Composable
fun MusicLibraryScreen(app: LisekApp, libraryId: String, nav: Nav) {
    val vm: MusicViewModel = viewModel(key = "music-$libraryId") { MusicViewModel(app, libraryId) }
    val state by vm.state.collectAsState()
    val dimens = LocalDimens.current
    val grid = rememberLazyGridState()
    val library = state.libraries.firstOrNull { it.id == libraryId }

    val nearEnd by remember {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= grid.layoutInfo.totalItemsCount - 10
        }
    }
    LaunchedEffect(nearEnd, state.albums.size, state.artists.size, state.tracks.size) { if (nearEnd) vm.loadMore() }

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
            state = grid,
            columns = GridCells.Adaptive(dimens.posterWidth + 16.dp),
            contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            fullLine {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        library?.name.orEmpty(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Tokens.TextPrimary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(MusicTab.entries) { tab -> ChoiceChip(stringResource(tab.label), tab == state.tab, { vm.setTab(tab) }) }
                    }
                    val genre = state.genre
                    if (genre != null && (state.tab == MusicTab.Albums || state.tab == MusicTab.Tracks)) {
                        LisekButton(
                            stringResource(R.string.music_genre_clear, genre),
                            onClick = { vm.setGenre(null) },
                            primary = false,
                            icon = R.drawable.ic_close,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    LisekTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = stringResource(R.string.library_filter),
                        imeAction = ImeAction.Done,
                        onDone = { focusManager.clearFocus() },
                        modifier = Modifier.padding(top = 12.dp).widthIn(max = 480.dp).fillMaxWidth(),
                    )
                }
            }
            val error = state.error
            when (state.tab) {
                MusicTab.Albums -> itemsIndexed(state.albums, key = { _, a -> "al-" + a.id }) { _, album ->
                    AlbumCard(app, album, { nav.album(album.id) }, width = null)
                }
                MusicTab.Artists -> itemsIndexed(state.artists, key = { _, a -> "ar-" + a.id }) { _, artist ->
                    ArtistCard(app, artist, { nav.artist(artist.id) })
                }
                MusicTab.Genres -> itemsIndexed(state.genres, key = { _, g -> "ge-" + g.name }) { _, genre ->
                    GenreCard(genre) {
                        filter = ""
                        vm.setGenre(genre.name)
                    }
                }
                MusicTab.Playlists -> itemsIndexed(state.playlists, key = { _, p -> "pl-" + p.id }) { _, playlist ->
                    PlaylistCard(playlist, { nav.playlist(playlist.id) })
                }
                MusicTab.Tracks -> trackList(app, state.tracks, nav, numbered = false)
                MusicTab.Liked -> trackList(app, state.liked, nav, numbered = false)
            }
            if (state.loading) fullLine { Box(Modifier.fillMaxWidth().height(96.dp)) { Loading() } }
            if (error != null) {
                fullLine { ErrorState(stringResource(errorMessage(error)), vm::loadMore, Modifier.height(200.dp)) }
            } else if (!state.loading && state.isEmptyTab()) {
                fullLine { Text(stringResource(if (state.query.isNotEmpty()) R.string.list_empty else if (state.tab == MusicTab.Genres) R.string.music_no_genres else R.string.music_empty), color = Tokens.TextMuted, modifier = Modifier.padding(24.dp)) }
            }
        }
    }
}

private fun MusicState.isEmptyTab() = when (tab) {
    MusicTab.Albums -> albums.isEmpty()
    MusicTab.Artists -> artists.isEmpty()
    MusicTab.Tracks -> tracks.isEmpty()
    MusicTab.Genres -> genres.isEmpty()
    MusicTab.Playlists -> playlists.isEmpty()
    MusicTab.Liked -> liked.isEmpty()
}

private val MusicTab.label: Int
    get() = when (this) {
        MusicTab.Albums -> R.string.music_albums
        MusicTab.Artists -> R.string.music_artists
        MusicTab.Tracks -> R.string.music_tracks
        MusicTab.Genres -> R.string.music_genres
        MusicTab.Playlists -> R.string.music_playlists
        MusicTab.Liked -> R.string.music_liked
    }

internal fun LazyGridScope.fullLine(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** "Play" and "Shuffle" above a track list, then one row per track. */
internal fun LazyGridScope.trackList(app: LisekApp, tracks: List<Track>, nav: Nav, numbered: Boolean, firstFocus: FocusRequester? = null) {
    if (tracks.isEmpty()) return
    fullLine { PlayButtons(app, tracks, Modifier.padding(vertical = 4.dp), firstFocus) }
    itemsIndexed(tracks, key = { i, t -> "tr-$i-${t.id}" }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { i, track ->
        TrackRow(app, track, if (numbered) (track.trackNumber ?: (i + 1)).toString() else null, nav) { app.audio.play(tracks, i) }
    }
}

@Composable
internal fun PlayButtons(app: LisekApp, tracks: List<Track>, modifier: Modifier = Modifier, firstFocus: FocusRequester? = null) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LisekButton(
            stringResource(R.string.play),
            onClick = { app.audio.play(tracks, 0) },
            icon = R.drawable.ic_play,
            modifier = if (firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier,
        )
        LisekButton(stringResource(R.string.music_shuffle), onClick = { app.audio.play(tracks, shuffle = true) }, primary = false, icon = R.drawable.ic_shuffle)
        LisekButton(stringResource(R.string.music_add_to_queue), onClick = { app.audio.enqueue(tracks) }, primary = false, icon = R.drawable.ic_queue)
    }
}

/** Square cover with the title and artist under it. */
@Composable
fun AlbumCard(app: LisekApp, album: Album, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp? = LocalDimens.current.posterWidth + 16.dp) {
    Column(if (width != null) modifier.width(width) else modifier.fillMaxWidth()) {
        Cover(album.coverPath?.let(app.api::absolute), album.title, Modifier.fillMaxWidth().aspectRatio(1f).focusCard(onClick))
        Text(album.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(listOfNotNull(album.artist.ifEmpty { null }, album.year?.toString()).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ArtistCard(app: LisekApp, artist: Artist, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(
            artist.coverPath?.let(app.api::absolute),
            artist.name,
            Modifier.fillMaxWidth().aspectRatio(1f).focusCard(onClick, shape = RoundedCornerShape(50)),
            icon = R.drawable.ic_user,
        )
        Text(artist.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(stringResource(R.string.music_album_count, artist.albumCount), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1)
    }
}

@Composable
private fun GenreCard(genre: Genre, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().focusCard(onClick).background(Tokens.Surface).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(genre.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.music_album_count, genre.albumCount), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1)
    }
}

@Composable
private fun PlaylistCard(playlist: Playlist, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).focusCard(onClick).background(Tokens.Surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_queue), null, tint = Tokens.Gold, modifier = Modifier.size(48.dp))
        }
        Text(playlist.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(stringResource(R.string.music_track_count, playlist.trackCount), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1)
    }
}

/** A cover image over a music-note placeholder. */
@Composable
internal fun Cover(url: String?, description: String?, modifier: Modifier, icon: Int = R.drawable.ic_music) {
    Box(modifier.background(Tokens.Surface), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, tint = Tokens.TextSubtle, modifier = Modifier.fillMaxSize(0.4f))
        if (url != null) AsyncImage(url, description, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

// ---- album, artist, playlist pages ----------------------------------------------

@Composable
fun AlbumScreen(app: LisekApp, albumId: String, nav: Nav) {
    val load = rememberLoad("album-$albumId") { app.api.album(albumId) }
    val state by load.state.collectAsState()
    MusicPage(state, { load.reload() }) { detail ->
        val album = detail.album
        val focus = remember { FocusRequester() }
        FocusSoon(focus)
        PageGrid {
            fullLine {
                Header(
                    cover = album.coverPath?.let(app.api::absolute),
                    kicker = stringResource(R.string.music_album),
                    title = album.title,
                    lines = listOf(
                        listOfNotNull(album.year?.toString(), album.genre).joinToString(" · "),
                        listOfNotNull(
                            stringResource(R.string.music_track_count, detail.tracks.size),
                            detail.tracks.sumOf { it.durationSeconds ?: 0.0 }.takeIf { it > 0 }?.let(::formatDuration),
                        ).joinToString(" · "),
                    ),
                    link = album.artist.takeIf { it.isNotEmpty() && album.artistId.isNotEmpty() },
                    onLink = { nav.artist(album.artistId) },
                )
            }
            trackList(app, detail.tracks, nav, numbered = true, firstFocus = focus)
        }
    }
}

@Composable
fun ArtistScreen(app: LisekApp, artistId: String, nav: Nav) {
    val load = rememberLoad("artist-$artistId") { app.api.artist(artistId) }
    val state by load.state.collectAsState()
    MusicPage(state, { load.reload() }) { artist ->
        val focus = remember { FocusRequester() }
        FocusSoon(focus)
        PageGrid {
            fullLine {
                Header(
                    cover = (artist.albums.firstOrNull { it.hasCover } ?: artist.appearsOn.firstOrNull { it.hasCover })?.coverPath?.let(app.api::absolute),
                    kicker = stringResource(R.string.music_artist),
                    title = artist.name,
                    lines = listOf(stringResource(R.string.music_album_count, artist.albums.size)),
                    round = true,
                )
            }
            if (artist.topTracks.isNotEmpty()) {
                fullLine { SectionTitle(stringResource(R.string.music_top_tracks)) }
                trackList(app, artist.topTracks, nav, numbered = false, firstFocus = focus)
            }
            for ((title, albums) in listOf(R.string.music_albums to artist.albums, R.string.music_appears_on to artist.appearsOn)) {
                if (albums.isEmpty()) continue
                fullLine { SectionTitle(stringResource(title)) }
                itemsIndexed(albums, key = { _, a -> "$title-${a.id}" }) { i, album ->
                    val m = if (artist.topTracks.isEmpty() && i == 0 && title == R.string.music_albums) Modifier.focusRequester(focus) else Modifier
                    AlbumCard(app, album, { nav.album(album.id) }, m, width = null)
                }
            }
        }
    }
}

@Composable
fun PlaylistScreen(app: LisekApp, playlistId: String, nav: Nav, onDeleted: () -> Unit) {
    val load = rememberLoad("playlist-$playlistId") { app.api.playlist(playlistId) }
    val state by load.state.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    MusicPage(state, { load.reload() }) { playlist ->
        val focus = remember { FocusRequester() }
        FocusSoon(focus)
        if (confirmDelete) {
            ConfirmDialog(
                title = stringResource(R.string.music_delete_playlist_title, playlist.name),
                confirm = stringResource(R.string.music_delete_playlist),
                onConfirm = {
                    confirmDelete = false
                    scope.launch { if (runCatching { app.api.deletePlaylist(playlist.id) }.isSuccess) onDeleted() }
                },
                onCancel = { confirmDelete = false },
            )
        }
        PageGrid {
            fullLine {
                Column {
                    Header(
                        cover = playlist.tracks.firstOrNull { it.hasCover }?.coverPath?.let(app.api::absolute),
                        kicker = stringResource(R.string.music_playlist),
                        title = playlist.name,
                        lines = listOf(
                            listOfNotNull(
                                stringResource(R.string.music_track_count, playlist.tracks.size),
                                playlist.tracks.sumOf { it.durationSeconds ?: 0.0 }.takeIf { it > 0 }?.let(::formatDuration),
                            ).joinToString(" · "),
                        ),
                    )
                    LisekButton(
                        stringResource(R.string.music_delete_playlist),
                        onClick = { confirmDelete = true },
                        primary = false,
                        icon = R.drawable.ic_trash,
                        modifier = Modifier.padding(top = 8.dp).then(if (playlist.tracks.isEmpty()) Modifier.focusRequester(focus) else Modifier),
                    )
                }
            }
            if (playlist.tracks.isEmpty()) {
                fullLine { Text(stringResource(R.string.list_empty), color = Tokens.TextMuted, modifier = Modifier.padding(vertical = 16.dp)) }
            }
            trackList(app, playlist.tracks, nav, numbered = true, firstFocus = focus)
        }
    }
}

@Composable
private fun <T> MusicPage(state: Load<T>, retry: () -> Unit, content: @Composable (T) -> Unit) {
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(errorMessage(state.error)), retry)
            is Load.Ok -> content(state.value)
        }
    }
}

@Composable
private fun PageGrid(content: LazyGridScope.() -> Unit) {
    val dimens = LocalDimens.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(dimens.posterWidth + 16.dp),
        contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, top = 16.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
        content = content,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

/** Cover on the left, kicker, title, facts and an optional link (the artist) on the right. */
@Composable
private fun Header(
    cover: String?,
    kicker: String,
    title: String,
    lines: List<String>,
    round: Boolean = false,
    link: String? = null,
    onLink: () -> Unit = {},
) {
    val dimens = LocalDimens.current
    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
        val shape = if (round) RoundedCornerShape(50) else Tokens.RadiusMd
        Cover(cover, title, Modifier.size(if (dimens.isTv) 200.dp else 128.dp).clip(shape))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(kicker.uppercase(), style = MaterialTheme.typography.labelLarge, color = Tokens.Gold)
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Tokens.TextPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (link != null) {
                Text(
                    link,
                    style = MaterialTheme.typography.titleMedium,
                    color = Tokens.TextBody,
                    modifier = Modifier.focusCard(onLink, focusScale = 1f).padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            for (line in lines) if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
            Spacer(Modifier.height(4.dp))
        }
    }
}
