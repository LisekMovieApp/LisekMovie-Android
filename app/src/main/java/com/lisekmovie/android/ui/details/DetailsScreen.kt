package com.lisekmovie.android.ui.details

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Collection
import com.lisekmovie.android.data.Credit
import com.lisekmovie.android.data.Episode
import com.lisekmovie.android.data.FileMark
import com.lisekmovie.android.data.FileStatus
import com.lisekmovie.android.data.ItemDetails
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.data.SeasonCard
import com.lisekmovie.android.data.WatchState
import com.lisekmovie.android.ui.Load
import com.lisekmovie.android.ui.browse.roleLabel
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.FileChip
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.LocalFileMarks
import com.lisekmovie.android.ui.components.LocalFocusMemory
import com.lisekmovie.android.ui.components.MediaRow
import com.lisekmovie.android.ui.components.PersonCard
import com.lisekmovie.android.ui.components.PosterCard
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.bleedTop
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.components.labelWidth
import com.lisekmovie.android.ui.components.statusBarHeight
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.rememberLoad
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import com.lisekmovie.android.ui.together.ShareRoomDialog
import com.lisekmovie.android.ui.together.rememberCanWatchTogether
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

data class DetailsData(
    val item: MediaItem,
    val details: ItemDetails?,
    val state: WatchState?,
    val seasons: List<SeasonCard>,
    val credits: List<Credit> = emptyList(),
    val collection: Collection? = null,
    /** Whether the file is missing or was replaced; null: not known, which never stops playing. */
    val file: FileStatus? = null,
)

/** Movie / series page (web `/media/[id]`): backdrop, poster, facts, play, seasons and episodes. */
@Composable
fun DetailsScreen(app: LisekApp, itemId: String, nav: Nav, resumeTick: Int) {
    val load = rememberLoad("details-$itemId", resumeTick) {
        coroutineScope {
            val item = async { app.api.mediaItem(itemId) }
            val details = async { runCatching { app.api.itemDetails(itemId) }.getOrNull() }
            val state = async { runCatching { app.api.watchStateOf(itemId) }.getOrNull() }
            val file = async { runCatching { app.api.fileStatus(itemId) }.getOrNull() }
            val credits = async { runCatching { app.api.people(itemId) }.getOrDefault(emptyList()) }
            val media = item.await()
            val seasons = if (media.isSeries) runCatching { app.api.seasonCards(itemId) }.getOrDefault(emptyList()) else emptyList()
            val collection = if (media.isSeries) null else runCatching { app.api.collectionOf(itemId) }.getOrNull()
            DetailsData(media, details.await(), state.await(), seasons, credits.await(), collection, file.await())
        }
    }
    val state by load.state.collectAsState()
    Box(Modifier.fillMaxSize().background(Tokens.Base)) {
        when (val s = state) {
            Load.Loading -> Loading()
            is Load.Failed -> ErrorState(stringResource(errorMessage(s.error)), { load.reload() })
            is Load.Ok -> DetailsContent(app, s.value, nav, resumeTick)
        }
    }
}

@Composable
private fun DetailsContent(app: LisekApp, data: DetailsData, nav: Nav, resumeTick: Int) {
    val dimens = LocalDimens.current
    val item = data.item
    val details = data.details
    val missing = data.file?.isMissing ?: (LocalFileMarks.current.of(item.id) == FileMark.Missing)
    val playFocus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val memory = LocalFocusMemory.current
    LaunchedEffect(Unit) {
        // Back from a person or another film of the page: its card takes the focus.
        if (memory?.wanted != null) return@LaunchedEffect
        runCatching { playFocus.requestFocus() }
        // Focusing the button scrolls the backdrop off screen; the page should open at its top.
        delay(300)
        list.scrollToItem(0)
    }

    val seriesPlayId = data.seasons.firstOrNull { it.unwatchedCount > 0 }?.playId?.takeIf { it.isNotEmpty() }
        ?: data.seasons.firstOrNull()?.playId?.takeIf { it.isNotEmpty() }

    // Stream picker (films): null follows the playback settings.
    var audioPick by rememberSaveable(item.id) { mutableStateOf<Int?>(null) }
    var subtitlePick by rememberSaveable(item.id) { mutableStateOf<String?>(null) }

    // The film or episode a room is being opened for.
    var sharing by rememberSaveable(item.id) { mutableStateOf<String?>(null) }
    val canShare = rememberCanWatchTogether(app)
    sharing?.let { id ->
        ShareRoomDialog(
            app,
            id,
            onStart = { code, position ->
                sharing = null
                nav.watchTogether(id, code, position)
            },
            onClose = { sharing = null },
        )
    }

    // Bumped when "mark season watched" changes the episodes, to reload them.
    var seasonTick by remember { mutableIntStateOf(0) }
    var selectedSeason by rememberSaveable(item.id) {
        mutableIntStateOf(data.seasons.firstOrNull { it.unwatchedCount > 0 }?.season ?: data.seasons.firstOrNull()?.season ?: -1)
    }

    val top = statusBarHeight()
    Box(Modifier.fillMaxSize().bleedTop(top)) {
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            item {
                DetailsHeader(
                    app = app,
                    data = data,
                    statusBar = top,
                    playFocus = playFocus,
                    missing = missing && !item.isSeries,
                    onPlay = when {
                        !item.isSeries -> { startOver -> nav.playWith(item.id, startOver, audioPick, subtitlePick) }
                        seriesPlayId != null -> { _ -> nav.play(seriesPlayId, false) }
                        else -> null
                    },
                    onDownloads = nav.downloads,
                    onTogether = (if (item.isSeries) seriesPlayId else item.id)?.takeIf { canShare }?.let { id -> { sharing = id } },
                    picker = if (item.isSeries || details == null) null else {
                        { modifier -> StreamPicker(details, audioPick, subtitlePick, { audioPick = it }, { subtitlePick = it }, modifier) }
                    },
                )
            }
            // Overview and facts (web: tagline, overview, then a dl of genres, director, writers, studios).
            item {
                Column(Modifier.padding(horizontal = dimens.pageX, vertical = 20.dp).widthIn(max = 900.dp)) {
                    details?.tagline?.takeIf { !dimens.isTv && it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyLarge, color = Tokens.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(12.dp))
                    }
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
            if (!item.isSeries && !missing && chapters.size > 1) {
                item(key = "scenes") {
                    Box(Modifier.padding(bottom = 16.dp)) {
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
                    Box(Modifier.padding(bottom = 16.dp)) {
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
                        Box(Modifier.padding(bottom = 16.dp)) {
                            MediaRow(stringResource(R.string.collection_from, collection.name)) {
                                items(collection.items, key = { it.id }) { film ->
                                    PosterCard(
                                        app.api.absolute(film.posterUrl),
                                        film.title,
                                        film.year?.toString(),
                                        { if (film.id == item.id) nav.collection(collection.id) else nav.details(film.id) },
                                        badge = if (film.id == item.id) stringResource(R.string.collection_kicker) else null,
                                        itemId = film.id,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (data.seasons.isNotEmpty()) {
                item {
                    Column {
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
                        SeasonEpisodes(
                            app, item, selectedSeason, nav, resumeTick + seasonTick,
                            seasonDone = data.seasons.firstOrNull { it.season == selectedSeason }?.unwatchedCount == 0,
                            onSeasonChanged = { seasonTick++ },
                            // With a remote a row is one stop: there the button on top opens a room.
                            onTogether = if (canShare && !dimens.isTv) ({ id -> sharing = id }) else null,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
        // The clock and status icons stay readable over the scrolled page.
        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 80 } }
        if (scrolled) Box(Modifier.fillMaxWidth().height(top).background(Color(0xD9000000)))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeasonEpisodes(
    app: LisekApp,
    series: MediaItem,
    season: Int,
    nav: Nav,
    resumeTick: Int,
    seasonDone: Boolean,
    onSeasonChanged: () -> Unit,
    onTogether: ((episodeId: String) -> Unit)?,
) {
    val seriesId = series.id
    val marks = LocalFileMarks.current
    val context = LocalContext.current
    val dimens = LocalDimens.current
    val canDownload = rememberCanDownload(app)
    val load = rememberLoad("season-$seriesId-$season", resumeTick) { app.api.season(seriesId, season) }
    val state by load.state.collectAsState()
    Column(Modifier.padding(horizontal = dimens.pageX).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val s = state) {
            Load.Loading -> Box(Modifier.fillMaxWidth().height(120.dp)) { Loading() }
            is Load.Failed -> Text(stringResource(errorMessage(s.error)), color = Tokens.Error)
            is Load.Ok -> {
                val present = s.value.episodes.filter { marks.of(it.id) != FileMark.Missing }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SeasonWatchedButton(app, series, season, seasonDone, onSeasonChanged)
                    if (canDownload && present.isNotEmpty()) SeasonDownloadButton(app, series, season, present)
                }
                s.value.episodes.forEach { episode ->
                    val missing = marks.of(episode.id) == FileMark.Missing
                    EpisodeRow(
                        app,
                        episode,
                        trailing = if (missing) null else {
                            {
                                Column {
                                    onTogether?.let { IconAction(R.drawable.ic_users, stringResource(R.string.together_watch), { it(episode.id) }) }
                                    if (canDownload) EpisodeDownloadIcon(app, episode.id, nav.downloads) { episodeDownload(app, series, season, episode) }
                                }
                            }
                        },
                    ) {
                        if (missing) Toast.makeText(context, R.string.file_play_unavailable, Toast.LENGTH_LONG).show() else nav.play(episode.id, false)
                    }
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
            LocalFileMarks.current.of(episode.id)?.let { FileChip(it, Modifier.padding(vertical = 4.dp)) }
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
internal fun clock(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

@Composable
private fun Fact(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.padding(vertical = 3.dp)) {
        Text(label, modifier = Modifier.width(labelWidth(104.dp)), color = Tokens.TextBody, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = Tokens.Gold, style = MaterialTheme.typography.bodyMedium)
    }
}
