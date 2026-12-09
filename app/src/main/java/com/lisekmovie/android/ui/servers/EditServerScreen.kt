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
import com.lisekmovie.android.data.ServerEntry
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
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
        val url = Addresses.normalize(address)
        when {
            url == null -> error = msgInvalid
            !Addresses.cleartextAllowed(url) -> error = msgHttps
            else -> {
                busy = true
                error = null
                scope.launch {
                    try {
                        val health = app.api.health(url)
                        if (health.service != "lisek-server") {
                            error = msgNotLisek
                            return@launch
                        }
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
                        )
                        if (existing != null && existing.url != key) app.store.clearToken(existing.id)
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
            if (!dimens.isTv) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
            }
        }
    }
}

/** Kept here so errorMessage stays the single mapping for login errors. */
internal fun loginError(e: Throwable) = errorMessage(e)
