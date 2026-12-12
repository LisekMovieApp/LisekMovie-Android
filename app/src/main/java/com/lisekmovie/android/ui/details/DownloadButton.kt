package com.lisekmovie.android.ui.details

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Download
import com.lisekmovie.android.data.DownloadStatus
import com.lisekmovie.android.data.Episode
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.download.Offline
import com.lisekmovie.android.player.OfflinePlayerActivity
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.theme.Tokens

/** Whether this phone and account may download (`GET /api/me/access`, asked once per server). */
@Composable
fun rememberCanDownload(app: LisekApp): Boolean {
    val context = LocalContext.current
    if (!Offline.available(context)) return false
    val server = app.session.collectAsState().value?.server?.id ?: return false
    val cached = AccessCache.value.takeIf { AccessCache.server == server }
    val allowed by produceState(cached ?: false, server) {
        if (cached == null) {
            // Unknown (older server, no answer): the button shows and the server decides.
            val result = runCatching { app.api.myAccess().canDownload }.getOrElse { true }
            AccessCache.server = server
            AccessCache.value = result
            value = result
        }
    }
    return allowed
}

private object AccessCache {
    var server: String? = null
    var value: Boolean? = null
}

/** The download of [itemId] on the signed-in server, followed live. */
@Composable
private fun rememberDownload(app: LisekApp, itemId: String): Download? {
    val all by app.offline.store.all.collectAsState()
    val server = app.session.collectAsState().value?.server?.id
    return all.firstOrNull { it.itemId == itemId && it.serverId == server }
}

/** Asks for the notification permission (Android 13+) once, then runs [action]: the download runs either way. */
@Composable
private fun rememberWithNotifications(action: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { action() }
    return {
        if (needsNotificationPermission(context)) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else action()
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

/** A film's entry in the downloads list. */
fun filmDownload(app: LisekApp, item: MediaItem, runtimeMinutes: Long?, positionSeconds: Double?): Download? {
    val server = app.session.value?.server?.id ?: return null
    return Download(
        itemId = item.id,
        serverId = server,
        title = item.title,
        imagePath = item.posterUrl,
        durationSeconds = runtimeMinutes?.let { it * 60.0 },
        positionSeconds = positionSeconds ?: 0.0,
    )
}

/** An episode's entry in the downloads list (with the series poster). */
fun episodeDownload(app: LisekApp, series: MediaItem, season: Int, episode: Episode): Download? {
    val server = app.session.value?.server?.id ?: return null
    return Download(
        itemId = episode.id,
        serverId = server,
        title = episode.title.orEmpty(),
        seriesTitle = series.title,
        season = season,
        episode = episode.episode,
        imagePath = series.posterUrl,
        durationSeconds = episode.durationSeconds ?: episode.runtimeMinutes?.let { it * 60.0 },
        positionSeconds = episode.positionSeconds,
        watched = episode.watched,
    )
}

/** A film's "Download" button: download, progress (opens the list), retry, or play from the phone. */
@Composable
fun DownloadButton(app: LisekApp, itemId: String, onDownloads: () -> Unit, entry: () -> Download?) {
    if (!rememberCanDownload(app)) return
    val context = LocalContext.current
    val d = rememberDownload(app, itemId)
    val start = rememberWithNotifications { entry()?.let(app.offline::enqueue) }
    if (d == null) {
        LisekButton(stringResource(R.string.download), start, primary = false, icon = R.drawable.ic_download)
        return
    }
    when (d.status) {
        DownloadStatus.Done -> LisekButton(
            stringResource(R.string.play_downloaded),
            { context.startActivity(OfflinePlayerActivity.intent(context, d.itemId, d.serverId)) },
            primary = false,
            icon = R.drawable.ic_check,
        )
        DownloadStatus.Failed, DownloadStatus.Waiting ->
            LisekButton(stringResource(R.string.download_retry), { app.offline.retry(d) }, primary = false, icon = R.drawable.ic_refresh)
        DownloadStatus.Queued, DownloadStatus.Running -> LisekButton(
            if (d.status == DownloadStatus.Running && d.sizeBytes > 0) {
                stringResource(R.string.downloading_percent, (d.fraction * 100).toInt())
            } else {
                stringResource(R.string.download_queued)
            },
            onDownloads,
            primary = false,
            icon = R.drawable.ic_download,
        )
    }
}

/** The small download icon of an episode row. */
@Composable
fun EpisodeDownloadIcon(app: LisekApp, itemId: String, onDownloads: () -> Unit, entry: () -> Download?) {
    val context = LocalContext.current
    val d = rememberDownload(app, itemId)
    val start = rememberWithNotifications { entry()?.let(app.offline::enqueue) }
    if (d == null) {
        IconAction(R.drawable.ic_download, stringResource(R.string.download), start)
        return
    }
    when (d.status) {
        DownloadStatus.Done -> IconAction(R.drawable.ic_check, stringResource(R.string.play_downloaded), {
            context.startActivity(OfflinePlayerActivity.intent(context, d.itemId, d.serverId))
        })
        DownloadStatus.Failed, DownloadStatus.Waiting -> IconAction(R.drawable.ic_refresh, stringResource(R.string.download_retry), { app.offline.retry(d) })
        DownloadStatus.Queued, DownloadStatus.Running -> Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            IconAction(R.drawable.ic_download, stringResource(R.string.downloads_title), onDownloads)
            if (d.status == DownloadStatus.Running && d.sizeBytes > 0) {
                CircularProgressIndicator(progress = { d.fraction }, modifier = Modifier.size(36.dp), color = Tokens.Gold, strokeWidth = 2.dp)
            } else {
                CircularProgressIndicator(modifier = Modifier.size(36.dp), color = Tokens.Gold, strokeWidth = 2.dp)
            }
        }
    }
}

/** "Download season": queues every episode of the page that is not saved yet. */
@Composable
fun SeasonDownloadButton(app: LisekApp, series: MediaItem, season: Int, episodes: List<Episode>) {
    val all by app.offline.store.all.collectAsState()
    val server = app.session.collectAsState().value?.server?.id
    val missing = episodes.filter { e -> all.none { it.itemId == e.id && it.serverId == server } }
    val start = rememberWithNotifications {
        missing.forEach { e -> episodeDownload(app, series, season, e)?.let(app.offline::enqueue) }
    }
    val allDone = episodes.all { e -> all.any { it.itemId == e.id && it.serverId == server && it.status == DownloadStatus.Done } }
    if (allDone) {
        Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.season_downloaded), tint = Tokens.Gold)
    } else if (missing.isEmpty()) {
        // Every episode is queued or downloading: the check comes once all are done.
        LisekButton(stringResource(R.string.season_downloading), {}, primary = false, enabled = false, icon = R.drawable.ic_download)
    } else {
        LisekButton(stringResource(R.string.download_season), start, primary = false, icon = R.drawable.ic_download)
    }
}
