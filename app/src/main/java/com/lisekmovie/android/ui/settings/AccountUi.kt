package com.lisekmovie.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import com.lisekmovie.android.data.PlaybackPrefs
import com.lisekmovie.android.data.SubtitleMode
import com.lisekmovie.android.data.SubtitleSize
import com.lisekmovie.android.player.Quality
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

/** Shortest new password the server takes (`lisek_auth::MIN_PASSWORD_LENGTH`). */
const val MIN_PASSWORD_LENGTH = 8

/** The message for a failed password change. */
fun passwordError(e: Throwable): Int = when ((e as? ApiException)?.code) {
    "incorrect_current_password" -> R.string.password_wrong_current
    "password_must_differ" -> R.string.password_must_differ
    "invalid_password" -> R.string.password_too_short
    "too_many_attempts" -> R.string.error_too_many_attempts
    "connect" -> R.string.error_connect
    else -> R.string.error_generic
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
    var error by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    fun send() {
        if (busy) return
        error = when {
            askCurrent && current.isEmpty() -> R.string.password_current_required
            new.isEmpty() || new != repeat -> R.string.password_mismatch
            new.length < MIN_PASSWORD_LENGTH -> R.string.password_too_short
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
        error?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = Tokens.Error) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LisekButton(stringResource(R.string.password_save), onClick = ::send, enabled = !busy)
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
        Text(
            stringResource(R.string.account_signed_in, signedIn.username, signedIn.server.name),
            style = MaterialTheme.typography.bodyLarge,
            color = Tokens.TextPrimary,
        )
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
                    app.passwordChanged(it.token)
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

/** Playback: languages, subtitles, quality and autoplay, as on desktop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaybackSection(app: LisekApp, firstModifier: Modifier = Modifier) {
    val prefs by app.playback.value.collectAsState()
    val context = LocalContext.current
    var quality by remember { mutableStateOf(Quality.saved(context)) }
    val store = app.playback

    @Composable
    fun <T> Choices(title: String, options: List<Pair<T, String>>, current: T, onPick: (T) -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(title)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (value, name) -> ChoiceChip(name, value == current, { onPick(value) }) }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsSection(stringResource(R.string.settings_playback))
        LisekTextField(
            prefs.audioLanguages,
            { v -> store.update { it.copy(audioLanguages = v) } },
            stringResource(R.string.settings_audio_languages),
            firstModifier.fillMaxWidth(),
            placeholder = PlaybackPrefs.DEFAULT_LANGUAGES,
        )
        LisekTextField(
            prefs.subtitleLanguages,
            { v -> store.update { it.copy(subtitleLanguages = v) } },
            stringResource(R.string.settings_subtitle_languages),
            Modifier.fillMaxWidth(),
            placeholder = PlaybackPrefs.DEFAULT_LANGUAGES,
            imeAction = ImeAction.Done,
        )
        Text(stringResource(R.string.settings_languages_hint), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        Choices(
            stringResource(R.string.settings_subtitles),
            listOf(
                SubtitleMode.Auto to stringResource(R.string.subs_auto),
                SubtitleMode.Always to stringResource(R.string.subs_always),
                SubtitleMode.ForcedOnly to stringResource(R.string.subs_forced),
                SubtitleMode.Off to stringResource(R.string.subs_off),
            ),
            prefs.subtitleMode,
        ) { v -> store.update { it.copy(subtitleMode = v) } }
        Choices(
            stringResource(R.string.settings_subtitle_size),
            listOf(
                SubtitleSize.Small to stringResource(R.string.subs_small),
                SubtitleSize.Medium to stringResource(R.string.subs_medium),
                SubtitleSize.Large to stringResource(R.string.subs_large),
            ),
            prefs.subtitleSize,
        ) { v -> store.update { it.copy(subtitleSize = v) } }
        Choices(
            stringResource(R.string.settings_subtitle_background),
            PlaybackPrefs.BACKGROUNDS.map { it to "$it%" },
            prefs.subtitleBackground,
        ) { v -> store.update { it.copy(subtitleBackground = v) } }
        Choices(
            stringResource(R.string.settings_quality),
            Quality.entries.map { it to if (it == Quality.Original) stringResource(R.string.quality_original) else it.id },
            quality,
        ) { v ->
            Quality.save(context, v)
            quality = v
        }
        SettingsToggle(stringResource(R.string.settings_autoplay_next), null, prefs.autoplayNext) {
            store.update { it.copy(autoplayNext = !it.autoplayNext) }
        }
    }
}
