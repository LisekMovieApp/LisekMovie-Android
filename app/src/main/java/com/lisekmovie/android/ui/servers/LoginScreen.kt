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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiClient
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.DeviceCodeStart
import com.lisekmovie.android.data.DevicePoll
import com.lisekmovie.android.data.LoginResponse
import com.lisekmovie.android.ui.Message
import com.lisekmovie.android.ui.loginError
import com.lisekmovie.android.ui.secondsLeft
import com.lisekmovie.android.ui.text
import com.lisekmovie.android.ui.settings.PasswordForm
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.QrCode
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Login for one server (web panel's /login: logo, subtitle, form on a surface panel). */
@Composable
fun LoginScreen(app: LisekApp, serverId: String, expired: Boolean, onBack: () -> Unit) {
    val server = remember(serverId) { app.servers.value.firstOrNull { it.id == serverId } }
    var username by rememberSaveable { mutableStateOf(server?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(if (expired) Message(R.string.session_expired) else null) }
    var restricted by remember { mutableStateOf<LoginResponse?>(null) }
    // Sign-in with a code (device flow): the code shown while waiting for approval.
    var code by remember { mutableStateOf<DeviceCodeStart?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    // On TV the field only takes focus here; the keyboard opens on OK (see LisekTextField).
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    if (server == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    // Too many attempts: no new try until the countdown on the screen ends.
    val wait = error.secondsLeft()
    val canSubmit = !busy && wait == 0L && username.isNotBlank() && password.isNotEmpty()

    fun loggedIn(response: LoginResponse) {
        password = ""
        if (response.user.mustChangePassword) {
            // A restricted session: it can only set the new password (as on desktop).
            restricted = response
        } else {
            app.signedIn(server, response, username)
        }
    }

    fun submit() {
        if (!canSubmit) return
        val base = server.baseUrl ?: return
        busy = true
        error = null
        scope.launch {
            try {
                loggedIn(app.api.login(base, username, password))
            } catch (e: ApiException) {
                error = loginError(e)
            } finally {
                busy = false
            }
        }
    }

    fun startCode() {
        val base = server.baseUrl ?: return
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                code = app.api.startDeviceCode(base)
            } catch (e: ApiException) {
                // An older server has no device codes.
                error = if (e.status == 404 || e.status == 405 || e.status == 400) Message(R.string.code_unsupported) else loginError(e)
            } finally {
                busy = false
            }
        }
    }

    // Polls while a code is shown; leaving the screen or Cancel stops it.
    LaunchedEffect(code) {
        val start = code ?: return@LaunchedEffect
        val base = server.baseUrl ?: return@LaunchedEffect
        var interval = start.interval.coerceIn(1, 60)
        while (true) {
            delay(interval * 1000)
            val poll = try {
                app.api.pollDeviceCode(base, start.deviceCode)
            } catch (e: ApiException) {
                // A dropped connection: keep waiting, the code is still valid.
                if (e.status == 0 && e.code == "connect") continue
                error = loginError(e)
                code = null
                return@LaunchedEffect
            }
            when (poll) {
                DevicePoll.Pending -> {}
                DevicePoll.SlowDown -> interval = (interval + 5).coerceAtMost(60)
                DevicePoll.Denied -> {
                    error = Message(R.string.code_denied)
                    code = null
                    return@LaunchedEffect
                }
                DevicePoll.Expired -> {
                    error = Message(R.string.code_expired)
                    code = null
                    return@LaunchedEffect
                }
                is DevicePoll.Approved -> {
                    code = null
                    loggedIn(poll.login)
                    return@LaunchedEffect
                }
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
                    onDone = { changed -> app.signedIn(server, changed, username) },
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
    code?.let { start ->
        val base = server.baseUrl ?: return
        CodeView(start, base, server.name, tv, onCancel = { code = null })
        return
    }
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
                error?.takeIf { it.until == null || wait > 0 }?.let { Text(it.text(), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Typing a password with a remote is slow: a code approved on the phone is easier.
                    LisekButton(stringResource(R.string.sign_in_with_code), onClick = ::startCode, primary = false, enabled = !busy)
                    LisekButton(stringResource(R.string.back_to_servers), onClick = onBack, primary = false)
                }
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
                error?.takeIf { it.until == null || wait > 0 }?.let { Text(it.text(), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium) }
                signIn(Modifier.fillMaxWidth().padding(top = 12.dp))
                LisekButton(
                    stringResource(R.string.sign_in_with_code),
                    onClick = ::startCode,
                    primary = false,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                LisekButton(stringResource(R.string.back_to_servers), onClick = onBack, primary = false, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * The approval page on the address this app uses for the server, with the
 * code filled in when [code] is given. The server's own
 * `verification_uri_complete` is built from the request's Host header,
 * which may be an address the phone cannot reach.
 */
internal fun codeLink(base: okhttp3.HttpUrl, code: String?): String {
    val page = ApiClient.join(base, "link")
    return if (code == null) page.toString() else page.newBuilder().addQueryParameter("code", code).build().toString()
}

/** The code to approve on another device: address, code and a QR code of the link. */
@Composable
private fun CodeView(start: DeviceCodeStart, base: okhttp3.HttpUrl, serverName: String, tv: Boolean, onCancel: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    val panel = Modifier
        .border(1.dp, Tokens.Surface, Tokens.RadiusLg)
        .background(Tokens.Surface.copy(alpha = 0.6f), Tokens.RadiusLg)
        .padding(24.dp)
    val details = @Composable {
        Text(stringResource(R.string.sign_in_with_code), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
        Text(serverName, style = MaterialTheme.typography.bodySmall, color = Tokens.Gold)
        Text(stringResource(R.string.code_hint), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody)
        Text(codeLink(base, null), style = MaterialTheme.typography.bodyLarge, color = Tokens.TextPrimary, fontWeight = FontWeight.SemiBold)
        Text(
            start.userCode,
            color = Tokens.Gold,
            fontSize = if (tv) 48.sp else 40.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 4.sp,
        )
        Text(stringResource(R.string.code_waiting), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
    }
    val qr = @Composable { side: androidx.compose.ui.unit.Dp ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QrCode(codeLink(base, start.userCode), Modifier.size(side))
            Text(stringResource(R.string.code_scan_hint), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        }
    }
    val cancel = @Composable { modifier: Modifier ->
        LisekButton(stringResource(R.string.cancel), onClick = onCancel, primary = false, modifier = modifier.focusRequester(cancelFocus))
    }

    if (tv) {
        Row(
            Modifier.fillMaxSize().background(Tokens.Base).padding(horizontal = 48.dp, vertical = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(48.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(panel.widthIn(max = 560.dp).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.logo_text), contentDescription = "LisekMovie", modifier = Modifier.width(160.dp))
                details()
                cancel(Modifier)
            }
            qr(240.dp)
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.logo_text), contentDescription = "LisekMovie", modifier = Modifier.width(160.dp))
            Spacer(Modifier.height(24.dp))
            Column(panel.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                details()
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { qr(200.dp) }
                cancel(Modifier.fillMaxWidth())
            }
        }
    }
}
