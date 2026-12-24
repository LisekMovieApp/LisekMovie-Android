package com.lisekmovie.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.BuildConfig
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.update.UpdateState
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/**
 * Settings and "about": the two update switches, the app version and
 * "Check for updates" with its result, as on the desktop client.
 */
@Composable
fun SettingsScreen(app: LisekApp, onBack: () -> Unit) {
    val settings = app.settings
    val updater = app.updater
    val check by settings.checkUpdates.collectAsState()
    val auto by settings.autoUpdate.collectAsState()
    val findServers by settings.findServers.collectAsState()
    val signedIn = app.session.collectAsState().value != null
    val dimens = LocalDimens.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Box(Modifier.fillMaxSize().background(Tokens.Base), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = dimens.pagePadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { PageHeader(stringResource(R.string.settings_title), onBack) }
            item { AccountSection(app, Modifier.focusRequester(firstFocus)) }
            item { ReportSection(app) }
            item { SettingsSection(stringResource(R.string.settings_updates)) }
            item {
                SettingsToggle(
                    title = stringResource(R.string.settings_check_updates),
                    hint = null,
                    checked = check,
                    modifier = if (signedIn) Modifier else Modifier.focusRequester(firstFocus),
                ) {
                    settings.setCheckUpdates(!check)
                    updater.applySettings()
                }
            }
            item {
                SettingsToggle(
                    title = stringResource(R.string.settings_auto_update),
                    hint = stringResource(R.string.settings_auto_update_hint),
                    checked = check && auto,
                    enabled = check,
                ) { settings.setAutoUpdate(!auto) }
            }
            item { SettingsSection(stringResource(R.string.settings_network)) }
            item {
                SettingsToggle(
                    title = stringResource(R.string.settings_find_servers),
                    hint = null,
                    checked = findServers,
                ) { settings.setFindServers(!findServers) }
            }
            item { SettingsSection(stringResource(R.string.settings_about)) }
            item {
                Text(
                    stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Tokens.TextPrimary,
                )
            }
            item { UpdateStatus(app) }
            item {
                Text(stringResource(R.string.about_dev_notice), style = MaterialTheme.typography.bodyMedium, color = Tokens.Gold)
            }
            item {
                Text(stringResource(R.string.about_privacy), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
            }
        }
    }
}

/** "Check for updates", then the result and its action. */
@Composable
private fun UpdateStatus(app: LisekApp) {
    val updater = app.updater
    val state by updater.state.collectAsState()
    val context = LocalContext.current
    val install = rememberInstaller(updater)
    val busy = state is UpdateState.Checking || state is UpdateState.Downloading
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LisekButton(
            stringResource(R.string.update_check),
            onClick = { updater.check() },
            primary = false,
            enabled = !busy && state !is UpdateState.Ready,
        )
        when (val s = state) {
            UpdateState.Idle -> Muted(stringResource(R.string.update_hint))
            UpdateState.Checking -> Muted(stringResource(R.string.update_checking))
            UpdateState.UpToDate -> Text(stringResource(R.string.update_up_to_date), color = Tokens.Success, style = MaterialTheme.typography.bodyMedium)
            is UpdateState.Failed -> Text(
                stringResource(R.string.update_failed) + "\n" + s.message,
                color = Tokens.Error,
                style = MaterialTheme.typography.bodyMedium,
            )
            is UpdateState.Available -> {
                Text(stringResource(R.string.update_available, s.release.version), color = Tokens.Gold, style = MaterialTheme.typography.bodyMedium)
                if (s.installable) {
                    LisekButton(stringResource(R.string.update_download), onClick = { updater.download(s.release) })
                } else {
                    LisekButton(stringResource(R.string.update_open_page), onClick = { context.openUrl(s.release.url) })
                }
            }
            is UpdateState.Downloading -> {
                Muted(stringResource(R.string.update_downloading, s.version, progressText(s.received, s.total)))
                if (s.total > 0) {
                    LinearProgressIndicator(
                        progress = { (s.received.toFloat() / s.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = Tokens.Gold,
                        trackColor = Tokens.White10,
                    )
                }
            }
            is UpdateState.Ready -> {
                Text(stringResource(R.string.update_ready, s.version), color = Tokens.Gold, style = MaterialTheme.typography.bodyMedium)
                LisekButton(stringResource(R.string.update_install), onClick = { install(s.file) })
                Muted(stringResource(R.string.update_confirm_note))
            }
        }
    }
}

@Composable
private fun Muted(text: String) = Text(text, color = Tokens.TextMuted, style = MaterialTheme.typography.bodyMedium)

@Composable
internal fun SettingLabel(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextBody)

@Composable
internal fun SettingsSection(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, color = Tokens.Gold, modifier = Modifier.padding(top = 12.dp))

/** A whole-row switch: one press of OK (or a tap) flips it. */
@Composable
internal fun SettingsToggle(
    title: String,
    hint: String?,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .focusCard({ if (enabled) onToggle() }, shape = Tokens.RadiusLg, focusScale = 1.02f)
            .background(Tokens.Surface)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Tokens.TextPrimary else Tokens.TextSubtle)
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
            }
        }
        Spacer(Modifier.size(16.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Tokens.OnGold,
                checkedTrackColor = Tokens.Gold,
                uncheckedThumbColor = Tokens.TextMuted,
                uncheckedTrackColor = Tokens.SurfaceSunken,
                uncheckedBorderColor = Tokens.Border,
            ),
        )
    }
}
