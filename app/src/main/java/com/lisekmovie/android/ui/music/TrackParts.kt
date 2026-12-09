package com.lisekmovie.android.ui.music

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Playlist
import com.lisekmovie.android.data.Track
import com.lisekmovie.android.data.formatDuration
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.settings.FocusSoon
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

/**
 * One track: number (or cover), title, artist and album, length, like and a menu
 * (play next, add to queue, add to playlist, album, artist). OK / a tap plays it.
 */
@Composable
fun TrackRow(app: LisekApp, track: Track, number: String?, nav: Nav, onPlay: () -> Unit) {
    val audio by app.audio.state.collectAsState()
    val likes by app.audio.likes.collectAsState()
    val liked = likes[track.id] ?: track.liked
    val current = audio.current?.id == track.id
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.music_action_failed)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .weight(1f)
                .focusCard(onPlay, focusScale = 1f)
                .background(if (current) Tokens.White10 else Tokens.Base)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (number != null) {
                Text(number, style = MaterialTheme.typography.bodyMedium, color = if (current) Tokens.Gold else Tokens.TextSubtle, modifier = Modifier.width(28.dp))
            } else {
                Cover(track.coverPath?.let(app.api::absolute), null, Modifier.size(40.dp).clip(Tokens.RadiusSm))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (current) Tokens.Gold else Tokens.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Tokens.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(formatDuration(track.durationSeconds), style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle)
        }
        IconAction(
            if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart,
            stringResource(if (liked) R.string.music_unlike else R.string.music_like),
            onClick = {
                scope.launch {
                    runCatching { app.audio.setLiked(track, !liked) }
                        .onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
                }
            },
        )
        Box {
            IconAction(R.drawable.ic_chevron_down, stringResource(R.string.music_more), onClick = { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Tokens.Surface) {
                MenuItem(stringResource(R.string.music_play_next)) { menu = false; app.audio.playNext(listOf(track)) }
                MenuItem(stringResource(R.string.music_add_to_queue)) { menu = false; app.audio.enqueue(listOf(track)) }
                MenuItem(stringResource(R.string.music_add_to_playlist)) { menu = false; addTo = true }
                if (track.albumId.isNotEmpty()) MenuItem(stringResource(R.string.music_go_to_album)) { menu = false; nav.album(track.albumId) }
                if (track.artistId.isNotEmpty()) MenuItem(stringResource(R.string.music_go_to_artist)) { menu = false; nav.artist(track.artistId) }
            }
        }
    }
    if (addTo) AddToPlaylistDialog(app, listOf(track)) { addTo = false }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text, color = Tokens.TextBody) }, onClick = onClick)
}

/** Shared frame of the music dialogs: dark card, title, content. */
@Composable
internal fun MusicDialog(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                .background(Tokens.Surface, Tokens.RadiusLg)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
            content()
        }
    }
}

@Composable
internal fun ConfirmDialog(title: String, confirm: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    FocusSoon(focus)
    MusicDialog(title, onCancel) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            LisekButton(stringResource(R.string.cancel), onClick = onCancel, primary = false, modifier = Modifier.focusRequester(focus))
            LisekButton(confirm, onClick = onConfirm)
        }
    }
}

/** Adds [tracks] to one of the account's playlists, or to a new one. */
@Composable
fun AddToPlaylistDialog(app: LisekApp, tracks: List<Track>, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playlists by remember { mutableStateOf<List<Playlist>?>(null) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val added = stringResource(R.string.music_added_to_playlist)
    val failed = stringResource(R.string.music_action_failed)
    LaunchedEffect(Unit) { playlists = runCatching { app.api.playlists() }.getOrDefault(emptyList()) }
    FocusSoon(focus)
    val ids = tracks.map { it.id }
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = runCatching { action() }.isSuccess
            Toast.makeText(context, if (ok) added else failed, Toast.LENGTH_SHORT).show()
            busy = false
            if (ok) onDone()
        }
    }
    MusicDialog(stringResource(R.string.music_add_to_playlist), onDone) {
        val list = playlists
        if (list == null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 80.dp)) { Loading() }
        } else {
            LazyColumn(Modifier.heightIn(max = if (LocalDimens.current.isTv) 260.dp else 320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(list, key = { it.id }) { playlist ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(if (playlist === list.first()) Modifier.focusRequester(focus) else Modifier)
                            .focusCard({ run { app.api.addToPlaylist(playlist.id, ids) } }, focusScale = 1f)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(playlist.name, color = Tokens.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.music_track_count, playlist.trackCount), color = Tokens.TextSubtle, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            LisekTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.music_new_playlist),
                imeAction = ImeAction.Done,
                modifier = Modifier.fillMaxWidth().then(if (list.isEmpty()) Modifier.focusRequester(focus) else Modifier),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                LisekButton(stringResource(R.string.cancel), onClick = onDone, primary = false)
                LisekButton(
                    stringResource(R.string.music_create_playlist),
                    onClick = { run { app.api.createPlaylist(name, ids) } },
                    enabled = name.isNotBlank() && !busy,
                )
            }
        }
    }
}
