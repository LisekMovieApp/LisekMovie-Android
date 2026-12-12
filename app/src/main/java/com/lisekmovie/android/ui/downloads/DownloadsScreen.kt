package com.lisekmovie.android.ui.downloads

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Download
import com.lisekmovie.android.data.DownloadStatus
import com.lisekmovie.android.data.DownloadStore
import com.lisekmovie.android.player.OfflinePlayerActivity
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.ProgressLine
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.settings.PageHeader
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/**
 * Films and episodes saved on this phone: progress of running downloads, play
 * (works without a connection), retry and delete. Open from the top bar, from
 * the server list and from the "cannot connect" page.
 */
@Composable
fun DownloadsScreen(app: LisekApp, onBack: () -> Unit, resumeTick: Int = 0) {
    val all by app.offline.store.all.collectAsState()
    val servers by app.servers.collectAsState()
    val dimens = LocalDimens.current
    val context = LocalContext.current
    val backFocus = remember { FocusRequester() }
    var deleting by remember { mutableStateOf<Download?>(null) }
    // Opening the page (or coming back to it) restarts what waits for the network.
    LaunchedEffect(resumeTick) { app.offline.resumeWaiting() }
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    val used = remember(all) { app.offline.store.usedBytes() }
    val free = remember(all) { app.offline.store.freeBytes() }

    deleting?.let { d ->
        ConfirmDelete(
            title = label(d),
            onDelete = {
                deleting = null
                app.offline.delete(d)
            },
            onCancel = { deleting = null },
        )
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            contentPadding = dimens.pagePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Box(Modifier.focusRequester(backFocus)) { PageHeader(stringResource(R.string.downloads_title), onBack) }
            }
            item {
                Text(
                    stringResource(R.string.downloads_space, DownloadStore.formatSize(used), DownloadStore.formatSize(free)),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.TextMuted,
                )
            }
            if (all.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.downloads_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Tokens.TextMuted,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            val sorted = all.sortedWith(compareByDescending<Download> { it.addedAt })
            items(sorted, key = { it.serverId + "/" + it.itemId }) { d ->
                DownloadRow(
                    app = app,
                    d = d,
                    serverName = if (servers.size > 1) servers.firstOrNull { it.id == d.serverId }?.name else null,
                    onPlay = { context.startActivity(OfflinePlayerActivity.intent(context, d.itemId, d.serverId)) },
                    onRetry = { app.offline.retry(d) },
                    onDelete = { deleting = d },
                )
            }
        }
    }
}

@Composable
private fun DownloadRow(
    app: LisekApp,
    d: Download,
    serverName: String?,
    onPlay: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    val done = d.status == DownloadStatus.Done
    Row(
        Modifier
            .fillMaxWidth()
            .focusCard(onClick = { if (done) onPlay() else if (d.status != DownloadStatus.Running) onRetry() }, shape = Tokens.RadiusLg, focusScale = 1.01f)
            .background(Tokens.SurfaceRaised)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(64.dp)
                .aspectRatio(2f / 3f)
                .clip(Tokens.RadiusMd)
                .background(Tokens.Surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_download), contentDescription = null, tint = Tokens.TextSubtle)
            val poster = app.offline.store.poster(d)
            if (poster.exists()) {
                AsyncImage(
                    model = Uri.fromFile(poster).toString(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            d.seriesTitle?.let {
                Text(
                    listOfNotNull(it, d.episodeCode).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.Gold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                d.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Tokens.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                statusText(d) + (serverName?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = if (d.status == DownloadStatus.Failed) Tokens.Error else Tokens.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val bar = if (done) d.watchProgress else d.fraction.takeIf { d.status == DownloadStatus.Running || it > 0f }
            if (bar != null) {
                Spacer(Modifier.height(6.dp))
                ProgressLine(bar, Modifier.widthIn(max = 280.dp))
            }
        }
        if (done) {
            IconAction(R.drawable.ic_play, stringResource(R.string.play), onPlay)
        } else if (d.status == DownloadStatus.Failed || d.status == DownloadStatus.Waiting) {
            IconAction(R.drawable.ic_refresh, stringResource(R.string.retry), onRetry)
        }
        IconAction(
            R.drawable.ic_trash,
            stringResource(if (done) R.string.download_delete else R.string.download_cancel),
            onDelete,
        )
    }
}

@Composable
private fun statusText(d: Download): String = when (d.status) {
    DownloadStatus.Done -> listOfNotNull(
        DownloadStore.formatSize(d.sizeBytes),
        when {
            d.watched -> stringResource(R.string.downloads_watched)
            d.pendingSync -> stringResource(R.string.downloads_not_synced)
            else -> null
        },
    ).joinToString(" · ")
    DownloadStatus.Running -> if (d.sizeBytes > 0) {
        stringResource(R.string.download_progress, DownloadStore.formatSize(d.downloadedBytes), DownloadStore.formatSize(d.sizeBytes))
    } else {
        stringResource(R.string.download_preparing)
    }
    DownloadStatus.Queued -> stringResource(R.string.download_queued)
    DownloadStatus.Waiting -> stringResource(R.string.download_waiting)
    DownloadStatus.Failed -> stringResource(
        if (d.error == "downloads_disabled") R.string.download_not_allowed else R.string.download_failed,
    )
}

private fun label(d: Download): String =
    listOfNotNull(d.seriesTitle, d.episodeCode, d.title.takeIf { it.isNotBlank() }).joinToString(" · ")

/** "Delete X?"; the focus starts on Cancel, as for servers. */
@Composable
private fun ConfirmDelete(title: String, onDelete: () -> Unit, onCancel: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .widthIn(max = 440.dp)
                .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                .background(Tokens.Surface, Tokens.RadiusLg)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.download_delete_title, title), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
            Text(stringResource(R.string.download_delete_body), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                LisekButton(stringResource(R.string.cancel), onClick = onCancel, primary = false, modifier = Modifier.focusRequester(cancelFocus))
                LisekButton(stringResource(R.string.delete), onClick = onDelete)
            }
        }
    }
}
