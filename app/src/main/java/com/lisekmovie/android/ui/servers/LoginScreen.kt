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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.LoginResponse
import com.lisekmovie.android.ui.settings.PasswordForm
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

/** Login for one server (web panel's /login: logo, subtitle, form on a surface panel). */
@Composable
fun LoginScreen(app: LisekApp, serverId: String, expired: Boolean, onBack: () -> Unit) {
    val server = remember(serverId) { app.servers.value.firstOrNull { it.id == serverId } }
    var username by rememberSaveable { mutableStateOf(server?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(if (expired) R.string.session_expired else null) }
    var restricted by remember { mutableStateOf<LoginResponse?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    // On TV the field only takes focus here; the keyboard opens on OK (see LisekTextField).
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    if (server == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val canSubmit = !busy && username.isNotBlank() && password.isNotEmpty()

    fun submit() {
        if (!canSubmit) return
        val base = server.baseUrl ?: return
        busy = true
        error = null
        scope.launch {
            try {
                val response = app.api.login(base, username, password)
                if (response.user.mustChangePassword) {
                    // A restricted session: it can only set the new password (as on desktop).
                    password = ""
                    restricted = response
                } else {
                    password = ""
                    app.signedIn(server, response.token, response.user.username.ifEmpty { username.trim() }, response.user.uiLanguage)
                }
            } catch (e: ApiException) {
                error = loginError(e)
            } finally {
                busy = false
            }
        }
    }

    restricted?.let { login ->
        val base = server.baseUrl ?: return
        Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Image(painterResource(R.drawable.logo_text), contentDescription = "LisekMovie", modifier = Modifier.width(160.dp))
                Text(stringResource(R.string.password_change), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
                Text(stringResource(R.string.password_change_required), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody)
                PasswordForm(
                    askCurrent = false,
                    submit = { _, new -> app.api.changePassword(null, new, base, login.token) },
                    onDone = { changed ->
                        app.signedIn(server, changed.token, changed.user.username.ifEmpty { username.trim() }, changed.user.uiLanguage)
                    },
                    onCancel = { restricted = null },
                    modifier = Modifier
                        .border(1.dp, Tokens.Surface, Tokens.RadiusLg)
                        .background(Tokens.Surface.copy(alpha = 0.6f), Tokens.RadiusLg)
                        .padding(24.dp),
                )
            }
        }
        return
    }

    val tv = LocalDimens.current.isTv
    val heading = @Composable {
        Image(painterResource(R.drawable.logo_text), contentDescription = "LisekMovie", modifier = Modifier.width(160.dp))
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.login_subtitle), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
        Text(server.name, style = MaterialTheme.typography.bodySmall, color = Tokens.Gold)
    }
    val usernameField = @Composable { modifier: Modifier ->
        LisekTextField(
            value = username,
            onValueChange = { username = it },
            label = stringResource(R.string.field_username),
            modifier = modifier.focusRequester(focus),
        )
    }
    val passwordField = @Composable { modifier: Modifier ->
        LisekTextField(
            value = password,
            onValueChange = { password = it },
            label = stringResource(R.string.field_password),
            password = true,
            imeAction = androidx.compose.ui.text.input.ImeAction.Go,
            onDone = ::submit,
            modifier = modifier,
        )
    }
    val signIn = @Composable { modifier: Modifier ->
        LisekButton(
            stringResource(if (busy) R.string.signing_in else R.string.sign_in),
            onClick = ::submit,
            enabled = canSubmit,
            modifier = modifier,
        )
    }
    val panel = Modifier
        .border(1.dp, Tokens.Surface, Tokens.RadiusLg)
        .background(Tokens.Surface.copy(alpha = 0.6f), Tokens.RadiusLg)
        .padding(24.dp)

    if (tv) {
        // The TV keyboard covers the lower half of the screen without resizing the page:
        // the form sits at the top, with Sign in beside the password so it stays in view.
        Row(
            Modifier.fillMaxSize().background(Tokens.Base).padding(horizontal = 48.dp, vertical = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(48.dp, Alignment.CenterHorizontally),
        ) {
            Column(Modifier.width(280.dp).padding(top = 24.dp)) { heading() }
            Column(panel.widthIn(max = 600.dp).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                usernameField(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    passwordField(Modifier.weight(1f))
                    signIn(Modifier)
                }
                error?.let { Text(stringResource(it), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium) }
                LisekButton(stringResource(R.string.back_to_servers), onClick = onBack, primary = false)
            }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            heading()
            Spacer(Modifier.height(24.dp))
            Column(panel.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                usernameField(Modifier.fillMaxWidth())
                passwordField(Modifier.fillMaxWidth())
                error?.let { Text(stringResource(it), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium) }
                signIn(Modifier.fillMaxWidth().padding(top = 12.dp))
                LisekButton(stringResource(R.string.back_to_servers), onClick = onBack, primary = false, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}