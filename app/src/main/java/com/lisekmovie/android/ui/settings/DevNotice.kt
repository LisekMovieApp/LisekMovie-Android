package com.lisekmovie.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/**
 * Tells the user once that the app is still in active development and bugs
 * can happen. Shown until it is closed; the settings page keeps the same
 * note under "About". On TV it is a dialog, so the D-pad lands on its button.
 */
@Composable
fun DevNoticeBar(app: LisekApp) {
    val dismissed by app.settings.devNoticeDismissed.collectAsState()
    if (dismissed) return
    val line = stringResource(R.string.dev_notice_bar)
    val ok = stringResource(R.string.dev_notice_ok)

    if (LocalDimens.current.isTv) {
        val focus = remember { FocusRequester() }
        FocusSoon(focus)
        Dialog(onDismissRequest = app.settings::dismissDevNotice) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                    .background(Tokens.Surface, Tokens.RadiusLg)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(line, style = MaterialTheme.typography.titleMedium, color = Tokens.Gold)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    LisekButton(ok, onClick = app.settings::dismissDevNotice, modifier = Modifier.focusRequester(focus))
                }
            }
        }
        return
    }

    Row(
        Modifier
            .padding(LocalDimens.current.pageX, 12.dp)
            .widthIn(max = 900.dp)
            .fillMaxWidth()
            .border(1.dp, Tokens.Border, Tokens.RadiusLg)
            .background(Tokens.Surface, Tokens.RadiusLg)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(line, color = Tokens.Gold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        LisekButton(ok, onClick = app.settings::dismissDevNotice, primary = false)
    }
}
