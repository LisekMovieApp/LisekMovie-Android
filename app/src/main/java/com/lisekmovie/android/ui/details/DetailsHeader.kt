package com.lisekmovie.android.ui.details

import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.FileDifference
import com.lisekmovie.android.data.FileMark
import com.lisekmovie.android.data.FileStatus
import com.lisekmovie.android.data.FlagsRequest
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.data.WatchState
import com.lisekmovie.android.ui.components.FileChip
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Top of the details page: backdrop band with the logo, poster, title, facts, actions
 * and [picker] (audio and subtitles). Centred on a phone; on a TV the poster is on the
 * left. The logo has its own space, above the poster or above the title.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailsHeader(
    app: LisekApp,
    data: DetailsData,
    statusBar: Dp,
    playFocus: FocusRequester,
    /** The film's file is not on the server: Play is off and says why. */
    missing: Boolean,
    onPlay: ((startOver: Boolean) -> Unit)?,
    onDownloads: () -> Unit,
    /** Opens a room for the film, or for the next episode of a series; null: not possible. */
    onTogether: (() -> Unit)?,
    picker: (@Composable (Modifier) -> Unit)?,
) {
    val dimens = LocalDimens.current
    val item = data.item
    val details = data.details
    val state = data.state
    val resumable = !item.isSeries && state?.inProgress == true
    val band = (if (dimens.isTv) 190.dp else 240.dp) + statusBar
    // How far the poster reaches up into the band.
    val overlap = if (dimens.isTv) 110.dp else 112.dp
    val posterWidth = if (dimens.isTv) 180.dp else 160.dp

    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(band)) {
            AsyncImage(
                model = app.api.absolute(item.backdropUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.45f,
                modifier = Modifier.fillMaxSize().background(Tokens.Surface),
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xCC000000), 0.4f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Tokens.Base)))
            if (item.logoUrl.isNotBlank()) {
                AsyncImage(
                    model = app.api.absolute(item.logoUrl),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = if (dimens.isTv) Alignment.BottomStart else Alignment.Center,
                    modifier = if (dimens.isTv) {
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = dimens.pageX + posterWidth + 32.dp, bottom = 20.dp)
                            .height(110.dp)
                            .widthIn(max = 420.dp)
                    } else {
                        Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = statusBar + 20.dp)
                            .height(band - statusBar - overlap - 32.dp)
                            .widthIn(max = 300.dp)
                    },
                )
            }
        }
        val poster = @Composable {
            AsyncImage(
                model = app.api.absolute(item.posterUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(posterWidth)
                    .aspectRatio(2f / 3f)
                    .clip(Tokens.RadiusLg)
                    .border(1.dp, Tokens.White10, Tokens.RadiusLg)
                    .background(Tokens.Surface),
            )
        }
        val info = @Composable { modifier: Modifier ->
            val side = if (dimens.isTv) Alignment.Start else Alignment.CenterHorizontally
            val align = if (dimens.isTv) TextAlign.Start else TextAlign.Center
            Column(modifier, horizontalAlignment = side) {
                Text(item.title, style = MaterialTheme.typography.headlineMedium, color = Color.White, textAlign = align)
                details?.tagline?.takeIf { dimens.isTv && it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody, fontWeight = FontWeight.SemiBold, textAlign = align)
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, side),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val runtime = details?.runtimeMinutes?.takeIf { !item.isSeries && it > 0 }
                    item.year?.let { Chip(it.toString()) }
                    if (runtime != null) Chip(runtimeText(runtime))
                    item.certification?.takeIf { it.isNotBlank() }?.let { Chip(it, gold = true) }
                    details?.rating?.takeIf { it > 0 }?.let { Chip("★ " + String.format(Locale.US, "%.1f", it)) }
                    if (runtime != null && !missing) {
                        val watched = if (resumable) state?.positionSeconds?.toLong() ?: 0L else 0L
                        Chip(endsAt(runtime * 60 - watched))
                    }
                }
                Spacer(Modifier.height(14.dp))
                DetailsActions(app, item, state, resumable, details?.runtimeMinutes, playFocus, missing, onPlay, onDownloads, onTogether)
                FileNote(data.file, missing, side)
                if (resumable) {
                    Spacer(Modifier.height(10.dp))
                    ProgressLine(state.progress, Modifier.widthIn(max = 280.dp))
                    Text(
                        stringResource(R.string.minutes_left, state.minutesLeft),
                        style = MaterialTheme.typography.bodySmall,
                        color = Tokens.TextMuted,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (picker != null) {
                    Spacer(Modifier.height(16.dp))
                    picker(Modifier.fillMaxWidth())
                }
            }
        }
        if (dimens.isTv) {
            Row(Modifier.padding(start = dimens.pageX, end = dimens.pageX, top = band - overlap)) {
                poster()
                Spacer(Modifier.width(32.dp))
                // The title starts where the band ends, so it never meets the logo.
                info(Modifier.weight(1f).padding(top = overlap))
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(start = dimens.pageX, end = dimens.pageX, top = band - overlap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                poster()
                Spacer(Modifier.height(16.dp))
                info(Modifier.fillMaxWidth())
            }
        }
    }
}

/** Saves a flag that the page already shows; `undo` puts it back when the server refuses. */
@Composable
private fun rememberSave(): (block: suspend () -> Unit, undo: () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return { block, undo ->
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
}

/**
 * The page's actions as round icons (web details page): gold Play, start over, watch
 * together, watched, favourite, download. Icons have no text, so with a remote the name of the focused one
 * is shown under the row. [onPlay] null: nothing to play yet.
 */
@Composable
private fun DetailsActions(
    app: LisekApp,
    item: MediaItem,
    state: WatchState?,
    resumable: Boolean,
    runtimeMinutes: Long?,
    playFocus: FocusRequester,
    missing: Boolean,
    onPlay: ((startOver: Boolean) -> Unit)?,
    onDownloads: () -> Unit,
    onTogether: (() -> Unit)?,
) {
    val isTv = LocalDimens.current.isTv
    val save = rememberSave()
    var favorite by remember(item.id) { mutableStateOf(state?.favorite == true) }
    var watched by remember(item.id) { mutableStateOf(state?.watched == true) }
    var focusedName by remember { mutableStateOf<String?>(null) }
    fun named(label: String) = Modifier.onFocusChanged {
        if (it.isFocused) focusedName = label else if (focusedName == label) focusedName = null
    }

    Column(horizontalAlignment = if (isTv) Alignment.Start else Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (missing) {
                val why = stringResource(R.string.file_play_unavailable)
                val context = LocalContext.current
                PlayRound(why, { Toast.makeText(context, why, Toast.LENGTH_LONG).show() }, named(why).focusRequester(playFocus), enabled = false)
            } else if (onPlay != null) {
                val play = stringResource(if (resumable) R.string.resume else R.string.play)
                PlayRound(play, { onPlay(false) }, named(play).focusRequester(playFocus))
                if (resumable) {
                    val over = stringResource(R.string.start_over)
                    IconAction(R.drawable.ic_replay, over, { onPlay(true) }, named(over), size = 48.dp)
                }
            }
            if (onTogether != null && !missing) {
                val together = stringResource(R.string.together_watch)
                IconAction(R.drawable.ic_users, together, onTogether, named(together), size = 48.dp)
            }
            if (!item.isSeries) {
                val label = stringResource(if (watched) R.string.mark_unwatched else R.string.mark_watched)
                IconAction(
                    R.drawable.ic_check,
                    label,
                    {
                        val next = !watched
                        watched = next
                        save({ app.api.setState(item.id, FlagsRequest(watched = next)) }) { watched = !next }
                    },
                    named(label),
                    size = 48.dp,
                    on = watched,
                )
            }
            val heart = stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)
            IconAction(
                if (favorite) R.drawable.ic_heart_filled else R.drawable.ic_heart,
                heart,
                {
                    val next = !favorite
                    favorite = next
                    save({ app.api.setState(item.id, FlagsRequest(favorite = next)) }) { favorite = !next }
                },
                named(heart),
                size = 48.dp,
                on = favorite,
            )
            if (!item.isSeries && !missing && rememberCanDownload(app)) {
                EpisodeDownloadIcon(app, item.id, onDownloads) { filmDownload(app, item, runtimeMinutes, state?.positionSeconds) }
            }
        }
        // The line is always there on a TV: the page does not jump as the focus moves.
        if (isTv) {
            Text(
                focusedName.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = Tokens.TextBody,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Why the film cannot be played, or what changed in its new file (web `FileStatusBar`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileNote(file: FileStatus?, missing: Boolean, side: Alignment.Horizontal) {
    val mark = if (missing) FileMark.Missing else if (file?.reuploadedAt != null) FileMark.Reuploaded else return
    val facts = if (missing) listOf(stringResource(R.string.file_missing_note)) else reuploadFacts(file)
    Spacer(Modifier.height(12.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp, side),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        FileChip(mark)
        facts.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Tokens.TextBody) }
    }
}

/** The day the file was replaced, then "Resolution: 720p → 1080p" for each fact that changed. */
@Composable
private fun reuploadFacts(file: FileStatus?): List<String> {
    val context = LocalContext.current
    val day = file?.reuploadedAt?.let(::parseUtc)?.let { DateFormat.getDateFormat(context).format(it) }
    val changes = file?.change?.differences.orEmpty().map { change ->
        val (label, before, after) = when (change) {
            is FileDifference.Height -> Triple(R.string.file_resolution, "${change.before}p", "${change.after}p")
            is FileDifference.Size -> Triple(R.string.file_size, Formatter.formatShortFileSize(context, change.before), Formatter.formatShortFileSize(context, change.after))
            is FileDifference.Codec -> Triple(R.string.file_codec, change.before, change.after)
            is FileDifference.Duration -> Triple(R.string.file_length, clock(change.before), clock(change.after))
        }
        "${stringResource(label)}: $before → $after"
    }
    return listOfNotNull(day) + changes
}

/** "2026-12-21T09:00:00Z" as the server writes it; null for anything else. */
private fun parseUtc(text: String): Date? = runCatching {
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(text)
}.getOrNull()

/** The round gold Play button. */
@Composable
private fun PlayRound(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier
            .size(if (LocalDimens.current.isTv) 58.dp else 48.dp)
            .focusCard(onClick, shape = CircleShape, focusScale = 1.1f, ring = Color.White)
            .background(if (enabled) Tokens.Gold else Tokens.White10),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_play), contentDescription = label, tint = if (enabled) Tokens.OnGold else Tokens.TextSubtle, modifier = Modifier.size(28.dp))
    }
}

/** Marks the shown season watched or not. It changes many episodes, so it keeps its words. */
@Composable
internal fun SeasonWatchedButton(app: LisekApp, series: MediaItem, season: Int, done: Boolean, onChanged: () -> Unit) {
    val save = rememberSave()
    var watched by remember(series.id, season) { mutableStateOf(done) }
    LisekButton(
        stringResource(if (watched) R.string.season_mark_unwatched else R.string.season_mark_watched, season),
        onClick = {
            val next = !watched
            watched = next
            save({
                app.api.setSeasonState(series.id, season, FlagsRequest(watched = next))
                onChanged()
            }) { watched = !next }
        },
        primary = false,
        icon = if (watched) R.drawable.ic_check else R.drawable.ic_bookmark,
    )
}

/** "1h 54m", or "48m" under an hour. */
@Composable
private fun runtimeText(minutes: Long): String = if (minutes >= 60) {
    stringResource(R.string.runtime_hm, (minutes / 60).toInt(), (minutes % 60).toInt())
} else {
    stringResource(R.string.runtime_m, minutes.toInt())
}

/** "Ends at 2:46" when played from now on; follows the clock. */
@Composable
private fun endsAt(secondsLeft: Long): String {
    val context = LocalContext.current
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(20_000)
            value = System.currentTimeMillis()
        }
    }
    val end = Date(now + secondsLeft.coerceAtLeast(0) * 1000)
    return stringResource(R.string.ends_at, DateFormat.getTimeFormat(context).format(end))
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
        style = if (LocalDimens.current.isTv) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        fontWeight = if (gold) FontWeight.SemiBold else FontWeight.Normal,
    )
}
