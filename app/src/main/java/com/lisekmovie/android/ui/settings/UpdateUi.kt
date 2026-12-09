package com.lisekmovie.android.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.net.toUri
import com.lisekmovie.android.R
import com.lisekmovie.android.update.UpdateState
import com.lisekmovie.android.update.Updater
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

/**
 * Opens Android's installer for a downloaded update. When the app may not
 * install apps yet, it first explains the one permission Android asks for and
 * opens its settings page.
 */
@Composable
fun rememberInstaller(updater: Updater): (File) -> Unit {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    if (asking) {
        InstallPermissionDialog(
            onOpenSettings = {
                asking = false
                context.startSafely(updater.unknownSourcesIntent())
            },
            onCancel = { asking = false },
        )
    }
    return { file ->
        if (updater.canInstall()) context.startSafely(updater.installIntent(file)) else asking = true
    }
}

private fun Context.startSafely(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.update_install_failed, Toast.LENGTH_LONG).show()
    }
}

fun Context.openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, url.toUri()))

/** "1.2 / 2.9 MB (41%)", or "1.2 MB" when the size is unknown. */
fun progressText(received: Long, total: Long): String {
    fun mb(b: Long) = String.format(Locale.ROOT, "%.1f", b / 1_048_576.0)
    return if (total > 0) "${mb(received)} / ${mb(total)} MB (${received * 100 / total}%)" else "${mb(received)} MB"
}

/**
 * Announces a new version, as the desktop bar does: "Download" (or "Install"
 * once it is downloaded and checked) and "Later". On phones it is a bar under
 * the page. On TV a question that needs an answer is a dialog, so the remote
 * lands on its buttons (a bar at the bottom would be out of the D-pad's way).
 */
@Composable
fun UpdateBar(updater: Updater, modifier: Modifier = Modifier) {
    val visible by updater.barVisible.collectAsState()
    val state by updater.state.collectAsState()
    if (!visible) return
    val context = LocalContext.current
    val install = rememberInstaller(updater)
    val isTv = LocalDimens.current.isTv

    val line: String
    val action: (@Composable (Modifier) -> Unit)?
    when (val s = state) {
        is UpdateState.Available -> {
            line = stringResource(R.string.update_available, s.release.version)
            action = { m ->
                if (s.installable) {
                    LisekButton(stringResource(R.string.update_download), onClick = { updater.download(s.release) }, modifier = m)
                } else {
                    LisekButton(stringResource(R.string.update_open_page), onClick = { context.openUrl(s.release.url) }, modifier = m)
                }
            }
        }
        is UpdateState.Downloading -> {
            line = stringResource(R.string.update_downloading, s.version, progressText(s.received, s.total))
            action = null
        }
        is UpdateState.Ready -> {
            line = stringResource(R.string.update_ready, s.version)
            action = { m -> LisekButton(stringResource(R.string.update_install), onClick = { install(s.file) }, modifier = m) }
        }
        is UpdateState.Failed -> {
            line = stringResource(R.string.update_failed) + " " + s.message
            action = null
        }
        else -> return
    }
    val progress = state as? UpdateState.Downloading

    if (isTv && action != null) {
        val focus = remember { FocusRequester() }
        FocusSoon(focus)
        Dialog(onDismissRequest = updater::hideBar) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                    .background(Tokens.Surface, Tokens.RadiusLg)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(line, style = MaterialTheme.typography.titleLarge, color = Tokens.Gold)
                if (state is UpdateState.Ready) {
                    Text(stringResource(R.string.update_confirm_note), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                    LisekButton(stringResource(R.string.update_later), onClick = updater::hideBar, primary = false)
                    action(Modifier.focusRequester(focus))
                }
            }
        }
        return
    }

    Column(
        modifier
            .padding(LocalDimens.current.pageX, 12.dp)
            .widthIn(max = 900.dp)
            .fillMaxWidth()
            .border(1.dp, Tokens.Border, Tokens.RadiusLg)
            .background(Tokens.Surface, Tokens.RadiusLg)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                line,
                color = if (state is UpdateState.Failed) Tokens.Error else Tokens.Gold,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            action?.invoke(Modifier)
            LisekButton(stringResource(R.string.update_later), onClick = updater::hideBar, primary = false)
        }
        if (progress != null && progress.total > 0) {
            LinearProgressIndicator(
                progress = { (progress.received.toFloat() / progress.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = Tokens.Gold,
                trackColor = Tokens.White10,
            )
        }
    }
}

/**
 * Moves the focus to [focus] once its dialog window has the focus: that comes
 * a moment after the first frame, and the D-pad must start on the main button.
 */
@Composable
private fun FocusSoon(focus: FocusRequester) {
    LaunchedEffect(focus) {
        repeat(5) {
            delay(200)
            if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

/** Explains Android's "install unknown apps" switch before opening it. */
@Composable
private fun InstallPermissionDialog(onOpenSettings: () -> Unit, onCancel: () -> Unit) {
    val openFocus = remember { FocusRequester() }
    FocusSoon(openFocus)
    Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                .background(Tokens.Surface, Tokens.RadiusLg)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.update_permission_title), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
            Text(stringResource(R.string.update_permission_body), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                LisekButton(stringResource(R.string.cancel), onClick = onCancel, primary = false)
                LisekButton(stringResource(R.string.update_open_settings), onClick = onOpenSettings, modifier = Modifier.focusRequester(openFocus))
            }
        }
    }
}

/** Back arrow and page title. */
@Composable
internal fun PageHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(R.drawable.ic_back, stringResource(R.string.back), onBack)
        Text(title, style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary, modifier = Modifier.padding(start = 8.dp))
    }
}
