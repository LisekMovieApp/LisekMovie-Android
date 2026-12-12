package com.lisekmovie.android.ui.servers

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.ServerEntry
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/** Server reachability shown on the list: version when online. */
private sealed interface Reach {
    data object Checking : Reach
    data class Online(val version: String) : Reach
    data object Offline : Reach

    /** Reached, but its certificate needs the user's decision: edit the server. */
    data object Certificate : Reach
}

/**
 * Start screen: saved servers (name, address, online/offline, version, account).
 * Opening a server uses its saved session, or asks to sign in.
 */
@Composable
fun ServersScreen(
    app: LisekApp,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onLogin: (String) -> Unit,
    onSettings: () -> Unit = {},
    onDownloads: () -> Unit = {},
) {
    val servers by app.servers.collectAsState()
    val reach = remember { mutableStateMapOf<String, Reach>() }
    val dimens = LocalDimens.current
    val firstFocus = remember { FocusRequester() }
    val showDownloads = com.lisekmovie.android.ui.home.hasDownloads(app)

    LaunchedEffect(servers) {
        for (server in servers) {
            val base = server.baseUrl ?: continue
            reach[server.id] = Reach.Checking
            val result = runCatching { app.api.health(base) }
            reach[server.id] = result.getOrNull()
                ?.takeIf { it.service == "lisek-server" }
                ?.let { Reach.Online(it.version) }
                ?: if ((result.exceptionOrNull() as? ApiException)?.certificate != null) Reach.Certificate else Reach.Offline
        }
    }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    // The trash icon only asks; on a remote it is one press away from the server card.
    var deleting by remember { mutableStateOf<ServerEntry?>(null) }
    deleting?.let { server ->
        ConfirmDeleteDialog(
            name = server.name,
            onDelete = {
                deleting = null
                app.removeServer(server.id)
            },
            onCancel = { deleting = null },
        )
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = dimens.pagePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.logo_text), contentDescription = "LisekMovie", modifier = Modifier.height(72.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.servers_title), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
                    if (servers.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.servers_empty), color = Tokens.TextMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            items(servers, key = { it.id }) { server ->
                ServerRow(
                    server = server,
                    reach = reach[server.id] ?: Reach.Checking,
                    signedIn = app.hasSession(server.id),
                    modifier = if (server == servers.first()) Modifier.focusRequester(firstFocus) else Modifier,
                    onOpen = { if (!app.open(server)) onLogin(server.id) },
                    onEdit = { onEdit(server.id) },
                    onDelete = { deleting = server },
                )
            }
            item {
                LisekButton(
                    stringResource(R.string.add_server),
                    onClick = onAdd,
                    primary = servers.isEmpty(),
                    icon = R.drawable.ic_plus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (servers.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier),
                )
            }
            if (showDownloads) {
                item {
                    LisekButton(
                        stringResource(R.string.downloads_title),
                        onClick = onDownloads,
                        primary = false,
                        icon = R.drawable.ic_download,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item {
                LisekButton(
                    stringResource(R.string.settings_title),
                    onClick = onSettings,
                    primary = false,
                    icon = R.drawable.ic_tune,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ServerRow(
    server: ServerEntry,
    reach: Reach,
    signedIn: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier
                .weight(1f)
                .focusCard(onOpen, shape = Tokens.RadiusLg, focusScale = 1.02f)
                .background(Tokens.Surface)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_tv), contentDescription = null, tint = Tokens.Gold, modifier = Modifier.size(28.dp))
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(server.name, style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(server.url, style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = when (reach) {
                    Reach.Checking -> stringResource(R.string.server_checking)
                    is Reach.Online -> stringResource(R.string.server_online, reach.version)
                    Reach.Offline -> stringResource(R.string.server_offline)
                    Reach.Certificate -> stringResource(R.string.server_certificate)
                }
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (reach == Reach.Offline || reach == Reach.Certificate) Tokens.Error else if (reach is Reach.Online) Tokens.Success else Tokens.TextSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // On its own line: appended to the status it wrapped out of the one visible line
                // on a phone, leaving "signed in as" with no name.
                val username = server.username
                if (signedIn && !username.isNullOrBlank()) {
                    Text(
                        stringResource(R.string.signed_in_as, username),
                        style = MaterialTheme.typography.bodySmall,
                        color = Tokens.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        IconAction(R.drawable.ic_settings, stringResource(R.string.edit_server), onEdit, Modifier.padding(start = 8.dp))
        IconAction(R.drawable.ic_trash, stringResource(R.string.delete_server), onDelete)
    }
}

/** "Delete server X?" in the panel style. Focus starts on Cancel so a stray OK deletes nothing. */
@Composable
private fun ConfirmDeleteDialog(name: String, onDelete: () -> Unit, onCancel: () -> Unit) {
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
            Text(stringResource(R.string.delete_server_title, name), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
            Text(stringResource(R.string.delete_server_body), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                LisekButton(stringResource(R.string.cancel), onClick = onCancel, primary = false, modifier = Modifier.focusRequester(cancelFocus))
                LisekButton(stringResource(R.string.delete), onClick = onDelete)
            }
        }
    }
}
