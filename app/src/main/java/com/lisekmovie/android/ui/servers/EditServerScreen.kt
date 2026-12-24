package com.lisekmovie.android.ui.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Addresses
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.CertificateIssue
import com.lisekmovie.android.data.Fingerprints
import com.lisekmovie.android.data.FoundServer
import com.lisekmovie.android.data.Health
import com.lisekmovie.android.data.ServerFinder
import com.lisekmovie.android.data.withServer
import com.lisekmovie.android.ui.components.focusCard
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import okhttp3.HttpUrl
import com.lisekmovie.android.data.ServerEntry
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Add or edit a server: address (IP or name, with or without port and
 * scheme, optional base path) and an own name. Saving tests the connection
 * and checks that the address answers like a LisekMovie server.
 */
@Composable
fun EditServerScreen(app: LisekApp, serverId: String?, onSaved: (ServerEntry) -> Unit, onBack: () -> Unit) {
    val existing = remember(serverId) { app.servers.value.firstOrNull { it.id == serverId } }
    var address by rememberSaveable { mutableStateOf(existing?.url.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // The server's certificate needs the user's decision (self-signed, or changed since accepted).
    var certificate by remember { mutableStateOf<Pair<HttpUrl, CertificateIssue>?>(null) }
    val findServers by app.settings.findServers.collectAsState()
    val scope = rememberCoroutineScope()
    val dimens = LocalDimens.current
    val focus = remember { FocusRequester() }
    // On TV the field only takes focus here; the keyboard opens on OK (see LisekTextField).
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val msgInvalid = stringResource(R.string.error_invalid_address)
    val msgHttps = stringResource(R.string.error_https_required)
    val msgNotLisek = stringResource(R.string.error_not_lisek)
    val msgSetup = stringResource(R.string.error_server_not_ready)
    val msgConnect = stringResource(R.string.error_connect)

    fun save() {
        // Without a port in the address this also tries the default port 8096.
        val candidates = Addresses.candidates(address)
        when {
            candidates.isEmpty() -> error = msgInvalid
            !candidates.all { Addresses.cleartextAllowed(it) } -> error = msgHttps
            else -> {
                busy = true
                error = null
                certificate = null
                scope.launch {
                    try {
                        var found: Pair<HttpUrl, Health>? = null
                        var reachedSomething = false
                        for (candidate in candidates) {
                            try {
                                val health = app.api.health(candidate)
                                reachedSomething = true
                                if (health.service == "lisek-server") {
                                    found = candidate to health
                                    break
                                }
                            } catch (e: ApiException) {
                                val issue = e.certificate
                                if (issue != null) {
                                    certificate = candidate to issue
                                    return@launch
                                }
                                if (e.status != 0) reachedSomething = true
                            }
                        }
                        if (found == null) {
                            error = if (reachedSomething) msgNotLisek else msgConnect
                            return@launch
                        }
                        val (url, health) = found
                        if (app.api.status(url).setupRequired) {
                            error = msgSetup
                            return@launch
                        }
                        val key = Addresses.key(url)
                        // Same address saved twice: keep one entry.
                        val sameAddress = app.servers.value.firstOrNull { it.url == key && it.id != existing?.id }
                        val base = existing ?: sameAddress
                        val entry = (base ?: ServerEntry(id = UUID.randomUUID().toString(), name = "", url = key)).copy(
                            name = name.trim().ifEmpty { url.host },
                            url = key,
                            version = health.version,
                            // Kept only for a certificate the user accepted for this address.
                            certSha256 = app.pinFor(url),
                        )
                        if (existing != null && existing.url != key) app.store.clearTokens(existing.id)
                        app.saveServer(entry)
                        onSaved(entry)
                    } catch (e: ApiException) {
                        error = if (e.status == 0) msgConnect else msgNotLisek
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = if (dimens.isTv) 720.dp else 520.dp)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(dimens.pagePadding)
                .padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (existing == null) R.string.add_server else R.string.edit_server),
                style = MaterialTheme.typography.headlineMedium,
                color = Tokens.TextPrimary,
            )
            LisekTextField(
                value = address,
                onValueChange = { address = it },
                label = stringResource(R.string.field_server),
                placeholder = stringResource(R.string.field_server_hint),
                keyboardType = KeyboardType.Uri,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            Text(stringResource(R.string.server_address_help), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
            val nameField = @Composable { modifier: Modifier ->
                LisekTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.field_server_name),
                    imeAction = ImeAction.Done,
                    onDone = ::save,
                    modifier = modifier,
                )
            }
            val buttons = @Composable {
                LisekButton(
                    stringResource(if (busy) R.string.server_testing else R.string.save_server),
                    onClick = ::save,
                    enabled = !busy && address.isNotBlank(),
                )
                LisekButton(stringResource(R.string.cancel), onClick = onBack, primary = false)
            }
            if (dimens.isTv) {
                // The TV keyboard covers the lower half of the screen without resizing the page:
                // Save and Cancel sit beside the last field so they stay in view above it.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    nameField(Modifier.weight(1f))
                    buttons()
                }
            } else {
                nameField(Modifier.fillMaxWidth())
            }
            Addresses.normalize(address)?.takeIf { !it.isHttps && Addresses.cleartextAllowed(it) }?.let {
                Text(stringResource(R.string.cleartext_warning), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
            }
            if (error != null) Text(error!!, color = Tokens.Error, style = MaterialTheme.typography.bodyMedium)
            certificate?.let { (url, issue) ->
                CertificatePrompt(
                    issue = issue,
                    onTrust = {
                        app.acceptCertificate(url, issue.found)
                        certificate = null
                        save()
                    },
                    onCancel = { certificate = null },
                )
            }
            if (existing == null && findServers) {
                FoundServers(app, enabled = !busy) { found ->
                    // The same way in as a typed address: http and certificate rules included.
                    address = Addresses.key(found.address)
                    if (name.isBlank()) name = found.name
                    save()
                }
            }
            if (!dimens.isTv) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
            }
        }
    }
}

/** Servers that answered on the local network, looked for while the page is visible. */
@Composable
private fun FoundServers(app: LisekApp, enabled: Boolean, onPick: (FoundServer) -> Unit) {
    var found by remember { mutableStateOf(emptyList<FoundServer>()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // A noisy network must not make the app ask addresses without end.
            ServerFinder(app).announcements().take(50).collect { announcement ->
                launch { announcement.check(app.api::hello)?.let { found = found.withServer(it) } }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.servers_found_title), style = MaterialTheme.typography.titleSmall, color = Tokens.TextBody)
        if (found.isEmpty()) {
            Text(stringResource(R.string.servers_found_none), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        }
        found.forEach { server ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .focusCard({ if (enabled) onPick(server) }, shape = Tokens.RadiusLg, focusScale = 1.02f)
                    .background(Tokens.Surface)
                    .padding(16.dp),
            ) {
                Text(server.name, style = MaterialTheme.typography.bodyLarge, color = Tokens.TextPrimary)
                Text(Addresses.key(server.address), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
            }
        }
    }
}

/**
 * Asks before trusting a certificate the system does not (desktop: the certificate dialog).
 * The fingerprint is shown so it can be compared with the server's own.
 */
@Composable
private fun CertificatePrompt(issue: CertificateIssue, onTrust: () -> Unit, onCancel: () -> Unit) {
    val changed = issue as? CertificateIssue.Changed
    val focus = remember { FocusRequester() }
    LaunchedEffect(issue) { runCatching { focus.requestFocus() } }
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, Tokens.Error, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(if (changed != null) R.string.cert_changed_title else R.string.cert_untrusted_title),
            style = MaterialTheme.typography.titleMedium,
            color = Tokens.Error,
        )
        Text(
            stringResource(if (changed != null) R.string.cert_changed_body else R.string.cert_untrusted_body),
            style = MaterialTheme.typography.bodyMedium,
            color = Tokens.TextPrimary,
        )
        if (changed != null) {
            Text(stringResource(R.string.cert_previous), style = MaterialTheme.typography.labelMedium, color = Tokens.TextMuted)
            Text(Fingerprints.display(changed.expected), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, fontFamily = FontFamily.Monospace)
        }
        Text(stringResource(R.string.cert_fingerprint), style = MaterialTheme.typography.labelMedium, color = Tokens.TextMuted)
        Text(Fingerprints.display(issue.found), style = MaterialTheme.typography.bodySmall, color = Tokens.TextPrimary, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Cancel first: the safe choice has the focus.
            LisekButton(stringResource(R.string.cancel), onClick = onCancel, modifier = Modifier.focusRequester(focus))
            LisekButton(stringResource(R.string.cert_trust), onClick = onTrust, primary = false)
        }
    }
}
