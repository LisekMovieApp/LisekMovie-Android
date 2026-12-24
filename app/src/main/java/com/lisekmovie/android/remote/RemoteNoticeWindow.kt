package com.lisekmovie.android.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.settings.FocusSoon
import com.lisekmovie.android.ui.theme.LisekTheme
import com.lisekmovie.android.ui.theme.Tokens

/**
 * The administrator's message over the whole screen, also over a playing video. A window of
 * its own: "OK" has the focus at once (the remote's OK closes it), Back closes it too, and
 * the focus under it returns to where it was.
 */
@Composable
internal fun RemoteNoticeWindow(remote: RemoteControl) {
    val shown by remote.shown.collectAsState()
    val notice = shown?.notice ?: return
    val context = LocalContext.current
    // A light status bar line must not appear over a full-screen video.
    val overVideo = context is VideoScreen
    LisekTheme(isTv = remember { Capabilities.isTv(context) }) {
        Dialog(
            onDismissRequest = remote::closeNotice,
            properties = DialogProperties(
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                if (overVideo && window != null) {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        hide(WindowInsetsCompat.Type.systemBars())
                        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
            val focus = remember { FocusRequester() }
            FocusSoon(focus)
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                val accent = if (notice.warning) Tokens.Warning else Tokens.Gold
                Column(
                    Modifier
                        .widthIn(max = 640.dp)
                        .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                        .background(Tokens.Surface, Tokens.RadiusLg)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        notice.title.ifEmpty {
                            stringResource(if (notice.warning) R.string.remote_warning else R.string.remote_message)
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = accent,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        notice.text,
                        // The button stays on the screen below a long text.
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.titleMedium,
                        color = Tokens.TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                    LisekButton(stringResource(R.string.remote_ok), onClick = remote::closeNotice, modifier = Modifier.focusRequester(focus))
                }
            }
        }
    }
}
