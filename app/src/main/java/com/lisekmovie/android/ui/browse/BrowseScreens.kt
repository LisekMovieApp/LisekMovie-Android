package com.lisekmovie.android.ui.browse

import com.lisekmovie.android.ui.components.LocalFocusMemory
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Collection
import com.lisekmovie.android.data.FileMark
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.data.Person
import com.lisekmovie.android.data.WatchState
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.LocalFileMarks
import com.lisekmovie.android.ui.components.MediaRow
import com.lisekmovie.android.ui.components.NavKey
import com.lisekmovie.android.ui.components.PosterCard
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/** The video libraries for the top bar; loaded once per screen, empty until then. */
@Composable
internal fun rememberLibraries(app: LisekApp): List<Library> {
    val load = rememberLoad("libraries") { app.api.libraries().filter { it.isShown } }
    val state by load.state.collectAsState()
    return (state as? Load.Ok)?.value.orEmpty()
}

private enum class ListFilter(val label: Int) {
    Continue(R.string.list_continue),
    Favorites(R.string.list_favorites),
    Watched(R.string.list_watched),
}

/**
 * My List (web `/my-list`): continue watching, favourites and watched from
 * `/api/me/list`, newest activity first. "Continue" cards open the player.
 */
@Composable
fun MyListScreen(app: LisekApp, nav: Nav, resumeTick: Int) {
    val marks = LocalFileMarks.current
    val dimens = LocalDimens.current
    val libraries = rememberLibraries(app)
    val load = rememberLoad("my-list", resumeTick) { app.api.watchList() }
    val state by load.state.collectAsState()
    var filter by rememberSaveable { mutableStateOf(ListFilter.Continue) }

    Column(Modifier.fillMaxSize().background(Tokens.Base)) {
        TopBar(libraries, NavKey.MY_LIST, nav)
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(errorMessage(s.error)), { load.reload() })
            is Load.Ok -> {
                val visible = s.value.filter {
                    when (filter) {
                        ListFilter.Continue -> it.inProgress
                        ListFilter.Favorites -> it.favorite
                        ListFilter.Watched -> it.watched
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (dimens.isTv) dimens.landscapeWidth else 156.dp),
                    contentPadding = PaddingValues(start = dimens.pageX, end = dimens.pageX, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            Text(
                                stringResource(R.string.nav_my_list),
                                style = MaterialTheme.typography.headlineMedium,
                                color = Tokens.TextPrimary,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (f in ListFilter.entries) ChoiceChip(stringResource(f.label), f == filter, { filter = f })
                            }
                        }
                    }
                    if (visible.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(stringResource(R.string.list_empty), color = Tokens.TextMuted, modifier = Modifier.padding(vertical = 24.dp))
                        }
                    }
                    items(visible, key = { it.id }) { entry ->
                        LandscapeCard(
                            imageUrl = app.api.absolute("/api/media/${entry.id}/backdrop"),
                            title = entry.title,
                            caption = listCaption(entry, filter == ListFilter.Continue),
                            progress = if (filter == ListFilter.Continue) entry.progress else null,
                            onClick = { if (filter == ListFilter.Continue && marks.of(entry.id) != FileMark.Missing) nav.play(entry.id, false) else nav.details(entry.id) },
                            width = null, // fills the grid cell
                            itemId = entry.id,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun listCaption(entry: WatchState, continuing: Boolean): String? {
    val episode = if (entry.season != null && entry.episode != null) {
        stringResource(R.string.episode_short, entry.season, entry.episode)
    } else {
        null
    }
    val left = if (continuing && entry.inProgress) stringResource(R.string.minutes_left, entry.minutesLeft) else null
    return listOfNotNull(episode, left).joinToString(" · ").ifEmpty { null }
}

/** A person (web `/person/[id]`): photo, dates, biography and their titles on this server. */
@Composable
fun PersonScreen(app: LisekApp, personId: String, nav: Nav) {
    val load = rememberLoad("person-$personId") { app.api.person(personId) }
    val state by load.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(R.string.person_load_failed), { load.reload() })
            is Load.Ok -> PersonContent(app, s.value, nav)
        }
    }
}

@Composable
private fun PersonContent(app: LisekApp, person: Person, nav: Nav) {
    val dimens = LocalDimens.current
    val firstFocus = remember { FocusRequester() }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val movies = person.filmography.filter { !it.item.isSeries }
    val series = person.filmography.filter { it.item.isSeries }
    // Coming back, the card that was opened takes the focus.
    val memory = LocalFocusMemory.current
    LaunchedEffect(Unit) { if (memory?.wanted == null) runCatching { firstFocus.requestFocus() } }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(dimens.rowGap / 2)) {
        item {
            Row(
                Modifier.padding(horizontal = dimens.pageX, vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Box(
                    Modifier
                        .width(if (dimens.isTv) 200.dp else 120.dp)
                        .aspectRatio(2f / 3f)
                        .clip(Tokens.RadiusMd)
                        .background(Tokens.Surface),
                ) {
                    AsyncImage(person.imageUrl?.let { app.api.absolute(it) }, person.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Column(Modifier.widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(person.name, style = MaterialTheme.typography.headlineMedium, color = Tokens.TextPrimary)
                    val ageAlive = person.age?.takeIf { person.deathDate == null }
                    person.birthDate?.let { Fact(stringResource(R.string.person_born), it + (ageAlive?.let { a -> " " + stringResource(R.string.person_age, a) } ?: "")) }
                    person.birthPlace?.let { Fact(stringResource(R.string.person_birth_place), it) }
                    person.deathDate?.let { Fact(stringResource(R.string.person_died), it + (person.age?.let { a -> " " + stringResource(R.string.person_age_at_death, a) } ?: "")) }
                    val bio = person.biography?.takeIf { it.isNotBlank() }
                    Text(
                        bio ?: stringResource(R.string.person_no_biography),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Tokens.TextBody,
                        maxLines = if (expanded) Int.MAX_VALUE else 6,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (bio != null && bio.length > 400) {
                        LisekButton(
                            stringResource(if (expanded) R.string.show_less else R.string.show_more),
                            onClick = { expanded = !expanded },
                            primary = false,
                            modifier = Modifier.focusRequester(firstFocus),
                        )
                    }
                }
            }
        }
        for ((title, list) in listOf(R.string.search_movies to movies, R.string.search_series to series)) {
            if (list.isEmpty()) continue
            item(key = "row-$title") {
                MediaRow(stringResource(title)) {
                    items(list, key = { it.item.id }) { credit ->
                        PosterCard(
                            app.api.absolute(credit.item.posterUrl),
                            credit.item.title,
                            credit.character?.takeIf { it.isNotBlank() } ?: credit.item.year?.toString(),
                            { nav.details(credit.item.id) },
                            modifier = if (credit === list.first() && list === (movies.ifEmpty { series })) Modifier.focusRequester(firstFocus) else Modifier,
                            itemId = credit.item.id,
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row {
        Text("$label: ", style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody)
    }
}

/** A collection (web `/collection/[id]`): backdrop, name, years and its films. */
@Composable
fun CollectionScreen(app: LisekApp, collectionId: String, nav: Nav) {
    val load = rememberLoad("collection-$collectionId") { app.api.collection(collectionId) }
    val state by load.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(R.string.collection_load_failed), { load.reload() })
            is Load.Ok -> CollectionContent(app, s.value, nav)
        }
    }
}

@Composable
private fun CollectionContent(app: LisekApp, collection: Collection, nav: Nav) {
    val dimens = LocalDimens.current
    val playFocus = remember { FocusRequester() }
    // Coming back, the card that was opened takes the focus.
    val memory = LocalFocusMemory.current
    LaunchedEffect(Unit) { if (memory?.wanted == null) runCatching { playFocus.requestFocus() } }
    val years = listOfNotNull(collection.firstYear, collection.lastYear).distinct().joinToString("–")
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(dimens.rowGap / 2)) {
        item {
            Box(Modifier.fillMaxWidth().height(if (dimens.isTv) 420.dp else 300.dp)) {
                AsyncImage(app.api.absolute(collection.backdropUrl), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Tokens.Base)))
                Column(
                    Modifier.align(Alignment.BottomStart).padding(horizontal = dimens.pageX, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(stringResource(R.string.collection_kicker).uppercase(), style = MaterialTheme.typography.labelLarge, color = Tokens.Gold)
                    Text(collection.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Tokens.TextPrimary)
                    Text(
                        listOf(stringResource(R.string.collection_film_count, collection.itemCount.toInt()), years).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Tokens.TextMuted,
                    )
                    collection.items.firstOrNull()?.let { first ->
                        LisekButton(
                            stringResource(R.string.play),
                            onClick = { nav.play(first.id, false) },
                            icon = R.drawable.ic_play,
                            modifier = Modifier.padding(top = 8.dp).focusRequester(playFocus),
                        )
                    }
                }
            }
        }
        item {
            MediaRow(stringResource(R.string.collection_films_title)) {
                items(collection.items, key = { it.id }) { item ->
                    PosterCard(app.api.absolute(item.posterUrl), item.title, item.year?.toString(), { nav.details(item.id) }, itemId = item.id)
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}
