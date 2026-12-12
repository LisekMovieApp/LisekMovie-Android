package com.lisekmovie.android.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import kotlinx.coroutines.delay
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Episode
import com.lisekmovie.android.data.ItemDetails
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.data.SeasonCard
import com.lisekmovie.android.data.WatchState
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.lisekmovie.android.data.Collection
import com.lisekmovie.android.data.Credit
import com.lisekmovie.android.data.FlagsRequest
import com.lisekmovie.android.ui.browse.roleLabel
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.MediaRow
import com.lisekmovie.android.ui.components.PersonCard
import com.lisekmovie.android.ui.components.PosterCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class DetailsData(
    val item: MediaItem,
    val details: ItemDetails?,
    val state: WatchState?,
    val seasons: List<SeasonCard>,
    val credits: List<Credit> = emptyList(),
    val collection: Collection? = null,
)

/** Movie / series page (web `/media/[id]`): backdrop, poster, facts, play, seasons and episodes. */
@Composable
fun DetailsScreen(app: LisekApp, itemId: String, nav: Nav, resumeTick: Int) {
    val load = rememberLoad("details-$itemId") {
        coroutineScope {
            val item = async { app.api.mediaItem(itemId) }
            val details = async { runCatching { app.api.itemDetails(itemId) }.getOrNull() }
            val state = async { runCatching { app.api.watchStateOf(itemId) }.getOrNull() }
            val credits = async { runCatching { app.api.people(itemId) }.getOrDefault(emptyList()) }
            val media = item.await()
            val seasons = if (media.isSeries) runCatching { app.api.seasonCards(itemId) }.getOrDefault(emptyList()) else emptyList()
            val collection = if (media.isSeries) null else runCatching { app.api.collectionOf(itemId) }.getOrNull()
            DetailsData(media, details.await(), state.await(), seasons, credits.await(), collection)
        }
    }
    LaunchedEffect(resumeTick) { if (resumeTick > 0) load.reload(silent = true) }
    val state by load.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(errorMessage(s.error)), { load.reload() })
            is Load.Ok -> DetailsContent(app, s.value, nav, resumeTick)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsContent(app: LisekApp, data: DetailsData, nav: Nav, resumeTick: Int) {
    val dimens = LocalDimens.current
    val item = data.item
    val details = data.details
    val playFocus = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) {
        runCatching { playFocus.requestFocus() }
        // Focusing the button scrolls the backdrop off screen; the page should open at its top.
        delay(300)
        list.scrollToItem(0)
    }

    val resumable = !item.isSeries && data.state?.inProgress == true
    val seriesPlayId = data.seasons.firstOrNull { it.unwatchedCount > 0 }?.playId?.takeIf { it.isNotEmpty() }
        ?: data.seasons.firstOrNull()?.playId?.takeIf { it.isNotEmpty() }

    // Stream picker (films): null follows the playback settings.
    var audioPick by rememberSaveable(item.id) { mutableStateOf<Int?>(null) }
    var subtitlePick by rememberSaveable(item.id) { mutableStateOf<String?>(null) }

    // Bumped when "mark season watched" changes the episodes, to reload them.
    var seasonTick by remember { mutableIntStateOf(0) }
    var selectedSeason by rememberSaveable(item.id) {
        mutableIntStateOf(data.seasons.firstOrNull { it.unwatchedCount > 0 }?.season ?: data.seasons.firstOrNull()?.season ?: -1)
    }

    LazyColumn(Modifier.fillMaxSize(), state = list) {
        // Backdrop band with scrims.
        item {
            Box(Modifier.fillMaxWidth().height(if (dimens.isTv) 220.dp else 240.dp)) {
                AsyncImage(
                    model = app.api.absolute(item.backdropUrl),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = 0.4f,
                    modifier = Modifier.fillMaxSize().background(Tokens.Surface),
                )
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xCC000000), 0.4f to Color.Transparent)))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Tokens.Base)))
                if (item.logoUrl.isNotBlank()) {
                    AsyncImage(
                        model = app.api.absolute(item.logoUrl),
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = if (dimens.isTv) {
                            Modifier.align(Alignment.Center).padding(top = 40.dp, bottom = 24.dp).widthIn(max = 360.dp)
                        } else {
                            // On phones the poster is pulled up 96 dp into this band: keep the logo above it.
                            Modifier.align(Alignment.TopCenter).padding(top = 40.dp).heightIn(max = 96.dp).widthIn(max = 300.dp)
                        },
                    )
                }
            }
        }
        // Poster + title, facts and actions.
        item {
            val poster = @Composable {
                Box(
                    Modifier
                        .width(if (dimens.isTv) 180.dp else 150.dp)
                        .aspectRatio(2f / 3f)
                        .clip(Tokens.RadiusLg)
                        .border(1.dp, Tokens.White10, Tokens.RadiusLg)
                        .background(Tokens.Surface),
                ) {
                    AsyncImage(model = app.api.absolute(item.posterUrl), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            val info = @Composable { modifier: Modifier ->
                Column(modifier) {
                    Text(item.title, style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    details?.tagline?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.year?.let { Chip(it.toString()) }
                        if (!item.isSeries) details?.runtimeMinutes?.let { Chip(stringResource(R.string.runtime_min, it.toInt())) }
                        item.certification?.takeIf { it.isNotBlank() }?.let { Chip(it, gold = true) }
                        details?.rating?.takeIf { it > 0 }?.let { Chip("★ " + String.format(java.util.Locale.US, "%.1f", it)) }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        when {
                            item.isSeries && seriesPlayId != null ->
                                LisekButton(stringResource(R.string.play), { nav.play(seriesPlayId, false) }, icon = R.drawable.ic_play, modifier = Modifier.focusRequester(playFocus))
                            !item.isSeries -> {
                                LisekButton(
                                    stringResource(if (resumable) R.string.resume else R.string.play),
                                    { nav.playWith(item.id, false, audioPick, subtitlePick) },
                                    icon = R.drawable.ic_play,
                                    modifier = Modifier.focusRequester(playFocus),
                                )
                                if (resumable) LisekButton(stringResource(R.string.start_over), { nav.playWith(item.id, true, audioPick, subtitlePick) }, primary = false, icon = R.drawable.ic_replay)
                            }
                        }
                    }
                    if (resumable) {
                        Spacer(Modifier.height(10.dp))
                        ProgressLine(data.state!!.progress, Modifier.widthIn(max = 280.dp))
                    }
                    if (!item.isSeries) {
                        Spacer(Modifier.height(10.dp))
                        DownloadButton(app, item.id, nav.downloads) {
                            filmDownload(app, item, details?.runtimeMinutes, data.state?.positionSeconds)
                        }
                    }
                    if (!item.isSeries && details != null) {
                        Spacer(Modifier.height(12.dp))
                        StreamPicker(details, audioPick, subtitlePick, { audioPick = it }, { subtitlePick = it })
                    }
                    Spacer(Modifier.height(10.dp))
                    StateToggles(
                        app, item, data.state,
                        season = if (item.isSeries) selectedSeason.takeIf { it >= 0 } else null,
                        seasonDone = data.seasons.firstOrNull { it.season == selectedSeason }?.let { it.unwatchedCount == 0 } == true,
                        onSeasonChanged = { seasonTick++ },
                    )
                }
            }
            if (dimens.isTv) {
                Row(Modifier.padding(horizontal = dimens.pageX).offset(y = (-120).dp), verticalAlignment = Alignment.Bottom) {
                    poster()
                    Spacer(Modifier.width(32.dp))
                    info(Modifier.weight(1f))
                }
            } else {
                Column(Modifier.padding(horizontal = dimens.pageX).offset(y = (-96).dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    poster()
                    Spacer(Modifier.height(16.dp))
                    info(Modifier.fillMaxWidth())
                }
            }
        }
        // Overview and facts (web: tagline, overview, then a dl of genres, director, writers, studios).
        item {
            Column(Modifier.padding(horizontal = dimens.pageX).offset(y = if (dimens.isTv) (-100).dp else (-80).dp).widthIn(max = 900.dp)) {
                item.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody, lineHeight = MaterialTheme.typography.bodyLarge.lineHeight)
                    Spacer(Modifier.height(16.dp))
                }
                details?.let { d ->
                    Fact(stringResource(R.string.genres), d.genres.joinToString(", "))
                    Fact(stringResource(R.string.director), d.directors.joinToString(", ") { it.name })
                    Fact(stringResource(R.string.writers), d.writers.joinToString(", ") { it.name })
                    Fact(stringResource(R.string.studios), d.studios.joinToString(", "))
                }
            }
        }
        val chapters = details?.chapters.orEmpty()
        if (!item.isSeries && chapters.size > 1) {
            item(key = "scenes") {
                Box(Modifier.offset(y = (-72).dp)) {
                    MediaRow(stringResource(R.string.scenes)) {
                        items(chapters, key = { it.index }) { chapter ->
                            LandscapeCard(
                                imageUrl = app.api.absolute(chapter.imageUrl),
                                title = chapter.title?.takeIf { it.isNotBlank() && !details!!.chaptersGenerated }
                                    ?: stringResource(R.string.scene_number, chapter.index + 1),
                                caption = clock(chapter.startSeconds),
                                progress = null,
                                onClick = { nav.playAt(item.id, chapter.startSeconds) },
                            )
                        }
                    }
                }
            }
        }
        if (data.credits.isNotEmpty()) {
            item(key = "cast") {
                Box(Modifier.offset(y = (-72).dp)) {
                    MediaRow(stringResource(R.string.cast_title)) {
                        items(data.credits, key = { it.personId + it.role + it.character.orEmpty() }) { credit ->
                            PersonCard(
                                imageUrl = credit.imageUrl?.let { app.api.absolute(it) },
                                name = credit.name,
                                role = credit.character?.takeIf { it.isNotBlank() } ?: roleLabel(credit.role),
                                onClick = { nav.person(credit.personId) },
                            )
                        }
                    }
                }
            }
        }
        data.collection?.let { collection ->
            val others = collection.items.filter { it.id != item.id }
            if (others.isNotEmpty()) {
                item(key = "collection") {
                    Box(Modifier.offset(y = (-72).dp)) {
                        MediaRow(stringResource(R.string.collection_from, collection.name)) {
                            items(collection.items, key = { it.id }) { film ->
                                PosterCard(
                                    app.api.absolute(film.posterUrl),
                                    film.title,
                                    film.year?.toString(),
                                    { if (film.id == item.id) nav.collection(collection.id) else nav.details(film.id) },
                                    badge = if (film.id == item.id) stringResource(R.string.collection_kicker) else null,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (data.seasons.isNotEmpty()) {
            item {
                Column(Modifier.offset(y = (-64).dp)) {
                    Text(
                        stringResource(R.string.seasons),
                        style = MaterialTheme.typography.titleMedium,
                        color = Tokens.TextPrimary,
                        modifier = Modifier.padding(horizontal = dimens.pageX, vertical = 8.dp),
                    )
                    LazyRow(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = dimens.pageX),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(data.seasons, key = { it.season }) { season ->
                            LisekButton(
                                season.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.season_n, season.season),
                                onClick = { selectedSeason = season.season },
                                primary = season.season == selectedSeason,
                            )
                        }
                    }
                }
            }
            if (selectedSeason >= 0) {
                item(key = "season-$selectedSeason") {
                    SeasonEpisodes(app, item, selectedSeason, nav, resumeTick + seasonTick)
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun SeasonEpisodes(app: LisekApp, series: MediaItem, season: Int, nav: Nav, resumeTick: Int) {
    val seriesId = series.id
    val dimens = LocalDimens.current
    val canDownload = rememberCanDownload(app)
    val load = rememberLoad("season-$seriesId-$season") { app.api.season(seriesId, season) }
    LaunchedEffect(resumeTick) { if (resumeTick > 0) load.reload(silent = true) }
    val state by load.state.collectAsState()
    Column(Modifier.offset(y = (-48).dp).padding(horizontal = dimens.pageX), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val s = state) {
            Load.Loading -> Box(Modifier.fillMaxWidth().height(120.dp)) { Loading() }
            is Load.Failed -> Text(stringResource(errorMessage(s.error)), color = Tokens.Error)
            is Load.Ok -> {
                if (canDownload && s.value.episodes.isNotEmpty()) SeasonDownloadButton(app, series, season, s.value.episodes)
                s.value.episodes.forEach { episode ->
                    EpisodeRow(
                        app,
                        episode,
                        trailing = if (!canDownload) null else {
                            { EpisodeDownloadIcon(app, episode.id, nav.downloads) { episodeDownload(app, series, season, episode) } }
                        },
                    ) { nav.play(episode.id, false) }
                }
            }
        }
    }
}

/** EpisodeCard of the web panel, as a row: 16:9 thumbnail, number and title, overview, progress. */
@Composable
private fun EpisodeRow(app: LisekApp, episode: Episode, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val dimens = LocalDimens.current
    Row(
        Modifier
            .fillMaxWidth()
            .focusCard(onClick, shape = Tokens.RadiusLg, focusScale = 1.01f)
            .background(Tokens.SurfaceRaised)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(if (dimens.isTv) 200.dp else 140.dp)
                .aspectRatio(16f / 9f)
                .clip(Tokens.RadiusMd)
                .background(Tokens.Surface),
        ) {
            AsyncImage(model = app.api.absolute(episode.thumbUrl), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            episode.progress?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(6.dp)) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                episode.number + (episode.title?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (episode.watched) Tokens.TextMuted else Tokens.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            episode.runtimeMinutes?.let {
                Text(stringResource(R.string.runtime_min, it.toInt()), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle)
            }
            episode.overview?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke()
    }
}

/** "1:02:03" / "4:05" for a scene's start. */
private fun clock(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/**
 * Favourite and watched buttons (web: the heart and the check on the details page).
 * A series marks the shown [season] watched; a film or episode marks itself.
 * The button changes at once and goes back when the server refuses.
 */
@Composable
private fun StateToggles(app: LisekApp, item: MediaItem, state: WatchState?, season: Int?, seasonDone: Boolean, onSeasonChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var favorite by remember(item.id) { mutableStateOf(state?.favorite == true) }
    var watched by remember(item.id) { mutableStateOf(state?.watched == true) }
    var seasonWatched by remember(item.id, season) { mutableStateOf(seasonDone) }
    fun save(block: suspend () -> Unit, undo: () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                undo()
                Toast.makeText(context, R.string.save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LisekButton(
            stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add),
            onClick = {
                val next = !favorite
                favorite = next
                save({ app.api.setState(item.id, FlagsRequest(favorite = next)) }) { favorite = !next }
            },
            primary = false,
            icon = if (favorite) R.drawable.ic_heart_filled else R.drawable.ic_heart,
        )
        if (!item.isSeries) {
            LisekButton(
                stringResource(if (watched) R.string.mark_unwatched else R.string.mark_watched),
                onClick = {
                    val next = !watched
                    watched = next
                    save({ app.api.setState(item.id, FlagsRequest(watched = next)) }) { watched = !next }
                },
                primary = false,
                icon = if (watched) R.drawable.ic_check else R.drawable.ic_bookmark,
            )
        } else if (season != null) {
            LisekButton(
                stringResource(if (seasonWatched) R.string.season_mark_unwatched else R.string.season_mark_watched, season),
                onClick = {
                    val next = !seasonWatched
                    seasonWatched = next
                    save({
                        app.api.setSeasonState(item.id, season, FlagsRequest(watched = next))
                        onSeasonChanged()
                    }) { seasonWatched = !next }
                },
                primary = false,
                icon = if (seasonWatched) R.drawable.ic_check else R.drawable.ic_bookmark,
            )
        }
    }
}

@Composable
private fun Chip(text: String, gold: Boolean = false) {
    Text(
        text,
        modifier = Modifier
            .clip(Tokens.RadiusSm)
            .border(1.dp, if (gold) Tokens.Gold.copy(alpha = 0.7f) else Tokens.White10, Tokens.RadiusSm)
            .background(if (gold) Color.Transparent else Tokens.White10)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        color = if (gold) Tokens.Gold else Tokens.TextSecondary,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (gold) FontWeight.SemiBold else FontWeight.Normal,
    )
}

@Composable
private fun Fact(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.padding(vertical = 3.dp)) {
        Text(label, modifier = Modifier.width(104.dp), color = Tokens.TextBody, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Tokens.Gold, style = MaterialTheme.typography.bodyMedium)
    }
}
