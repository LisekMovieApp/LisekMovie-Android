package com.lisekmovie.android.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.lisekmovie.android.BuildConfig
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.BugReportRequest
import com.lisekmovie.android.data.BugReports
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Longest side of an attached picture (JPEG); enough to read a screenshot. */
private const val PICTURE_SIDE = 1920

/**
 * "Report a problem": a description, a category, the app log and a picture, sent to the
 * server (`POST /api/reports`). Shown only when the server has the `bug_reports` feature.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReportSection(app: LisekApp) {
    val session by app.session.collectAsState()
    val signedIn = session ?: return
    var available by remember(signedIn.baseUrl) { mutableStateOf(false) }
    LaunchedEffect(signedIn.baseUrl) {
        available = runCatching { BugReports.FEATURE in app.api.features() }.getOrDefault(false)
    }
    if (!available) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isTv = LocalDimens.current.isTv
    var open by rememberSaveable { mutableStateOf(false) }
    var description by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("other") }
    var attachLog by rememberSaveable { mutableStateOf(true) }
    var picture by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sent by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching { readPicture(context, uri, PICTURE_SIDE) }
                    .onSuccess { picture = it; error = null }
                    .onFailure { error = R.string.report_picture_invalid }
            }
        }
    }

    fun send() {
        val text = description.trim()
        when {
            busy -> return
            text.isEmpty() -> { error = R.string.report_empty; return }
            text.length > BugReports.MAX_DESCRIPTION -> { error = R.string.report_too_long; return }
        }
        busy = true
        error = null
        scope.launch {
            try {
                val report = BugReportRequest(
                    description = text,
                    category = category,
                    appVersion = BuildConfig.VERSION_NAME,
                    platform = if (isTv) "android_tv" else "android",
                    osVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                    device = "${Build.MANUFACTURER} ${Build.MODEL}",
                    language = AppLanguage.current(context),
                    screen = "settings",
                    log = if (attachLog) BugReports.redact(BugReports.appLog()).ifBlank { null } else null,
                )
                val shot = picture
                app.api.sendBugReport(report, shot, shot?.let(BugReports::imageType))
                description = ""
                category = "other"
                picture = null
                sent = true
                open = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is ApiException && e.status == 429 -> R.string.report_rate_limited
                    e is ApiException && e.status == 0 -> R.string.report_unreachable
                    e is ApiException && e.status == 413 -> R.string.report_picture_too_large
                    else -> R.string.report_failed
                }
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSection(stringResource(R.string.report_title))
        Text(stringResource(R.string.report_intro), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
        if (!open) {
            if (sent) {
                Text(stringResource(R.string.report_thanks), style = MaterialTheme.typography.bodyMedium, color = Tokens.Success)
            }
            LisekButton(stringResource(R.string.report_open), onClick = { open = true; sent = false; error = null })
            return@Column
        }
        SettingLabel(stringResource(R.string.report_category))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BugReports.CATEGORIES.forEach { code ->
                ChoiceChip(stringResource(categoryName(code)), category == code, onClick = { category = code })
            }
        }
        LisekTextField(
            value = description,
            onValueChange = { description = it; error = null },
            label = stringResource(R.string.report_description),
            placeholder = stringResource(R.string.report_placeholder),
            imeAction = ImeAction.Default,
            lines = 5,
            modifier = Modifier.fillMaxWidth(),
        )
        SettingsToggle(
            title = stringResource(R.string.report_attach_log),
            hint = stringResource(R.string.report_privacy),
            checked = attachLog,
        ) { attachLog = !attachLog }
        // A TV has no photos to pick.
        if (!isTv) {
            val shot = picture
            if (shot == null) {
                LisekButton(
                    stringResource(R.string.report_add_picture),
                    onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                    primary = false,
                    enabled = !busy,
                )
            } else {
                Text(
                    stringResource(R.string.report_picture_added, shot.size / 1024),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Tokens.TextBody,
                )
                LisekButton(stringResource(R.string.report_remove_picture), onClick = { picture = null }, primary = false, enabled = !busy)
            }
        }
        error?.let { Text(stringResource(it), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LisekButton(
                stringResource(if (busy) R.string.report_sending else R.string.report_send),
                onClick = ::send,
                enabled = !busy,
            )
            LisekButton(stringResource(R.string.cancel), onClick = { open = false }, primary = false, enabled = !busy)
        }
    }
}

private fun categoryName(code: String): Int = when (code) {
    "playback" -> R.string.report_cat_playback
    "ui" -> R.string.report_cat_ui
    "account" -> R.string.report_cat_account
    "downloads" -> R.string.report_cat_downloads
    else -> R.string.report_cat_other
}
