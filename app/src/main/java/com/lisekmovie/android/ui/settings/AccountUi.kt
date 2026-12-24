package com.lisekmovie.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.LoginResponse
import com.lisekmovie.android.ui.Message
import com.lisekmovie.android.ui.limitMessage
import com.lisekmovie.android.ui.secondsLeft
import com.lisekmovie.android.ui.text
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

/** Shortest new password the server takes (`lisek_auth::MIN_PASSWORD_LENGTH`). */
const val MIN_PASSWORD_LENGTH = 8

/** The message for a failed password change. */
fun passwordError(e: Throwable): Message = when ((e as? ApiException)?.code) {
    "incorrect_current_password" -> Message(R.string.password_wrong_current)
    "password_must_differ" -> Message(R.string.password_must_differ)
    "invalid_password" -> Message(R.string.password_too_short)
    "too_many_attempts" -> limitMessage(e)
    "connect" -> Message(R.string.error_connect)
    else -> Message(R.string.error_generic)
}

/**
 * New password, twice, and the current one unless the server asks for a new
 * password right after login (it does not check the temporary one then).
 */
@Composable
fun PasswordForm(
    askCurrent: Boolean,
    submit: suspend (current: String?, new: String) -> LoginResponse,
    onDone: (LoginResponse) -> Unit,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Message?>(null) }
    val scope = rememberCoroutineScope()
    // Too many attempts: no new try until the countdown on the screen ends.
    val wait = error.secondsLeft()

    fun send() {
        if (busy || wait > 0) return
        error = when {
            askCurrent && current.isEmpty() -> Message(R.string.password_current_required)
            new.isEmpty() || new != repeat -> Message(R.string.password_mismatch)
            new.length < MIN_PASSWORD_LENGTH -> Message(R.string.password_too_short)
            else -> null
        }
        if (error != null) return
        busy = true
        scope.launch {
            try {
                val response = submit(current.takeIf { askCurrent }, new)
                current = ""
                new = ""
                repeat = ""
                onDone(response)
            } catch (e: Exception) {
                error = passwordError(e)
            } finally {
                busy = false
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (askCurrent) {
            LisekTextField(current, { current = it }, stringResource(R.string.password_current), Modifier.fillMaxWidth(), password = true)
        }
        LisekTextField(new, { new = it }, stringResource(R.string.password_new), Modifier.fillMaxWidth(), password = true)
        LisekTextField(
            repeat,
            { repeat = it },
            stringResource(R.string.password_repeat),
            Modifier.fillMaxWidth(),
            password = true,
            imeAction = ImeAction.Done,
            onDone = ::send,
        )
        Text(stringResource(R.string.password_hint, MIN_PASSWORD_LENGTH), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        error?.takeIf { it.until == null || wait > 0 }?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = Tokens.Error) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LisekButton(stringResource(R.string.password_save), onClick = ::send, enabled = !busy && wait == 0L)
            if (onCancel != null) LisekButton(stringResource(R.string.cancel), onClick = onCancel, primary = false, enabled = !busy)
        }
    }
}

/** Account: who is signed in, the interface language and a password change. */
@Composable
fun AccountSection(app: LisekApp, firstModifier: Modifier = Modifier) {
    val session by app.session.collectAsState()
    val signedIn = session ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var languageError by remember { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf(false) }
    var changed by rememberSaveable { mutableStateOf(false) }
    val language = AppLanguage.current(context)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSection(stringResource(R.string.settings_account))
        AccountHeader(app, signedIn)
        SettingLabel(stringResource(R.string.settings_ui_language))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("pl" to "Polski", "en" to "English").forEach { (code, name) ->
                ChoiceChip(name, language == code, modifier = if (code == "pl") firstModifier else Modifier, onClick = {
                    if (language != code) {
                        languageError = false
                        scope.launch { runCatching { app.setLanguage(code) }.onFailure { languageError = true } }
                    }
                })
            }
        }
        if (languageError) Text(stringResource(R.string.save_failed), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium)
        if (changing) {
            PasswordForm(
                askCurrent = true,
                submit = { current, new -> app.api.changePassword(current, new) },
                onDone = {
                    app.passwordChanged(it)
                    changing = false
                    changed = true
                },
                onCancel = { changing = false },
            )
        } else {
            LisekButton(stringResource(R.string.password_change), onClick = { changing = true; changed = false }, primary = false)
            if (changed) Text(stringResource(R.string.password_changed), color = Tokens.Success, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
