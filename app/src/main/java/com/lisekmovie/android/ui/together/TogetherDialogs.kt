package com.lisekmovie.android.ui.together

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.Room
import com.lisekmovie.android.data.Together
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.QrCode
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Whether the signed-in server can keep players together. */
@Composable
fun rememberCanWatchTogether(app: LisekApp): Boolean {
    val server = app.session.collectAsState().value?.server?.id
    val can by produceState(false, server) {
        value = server != null && runCatching { Together.FEATURE in app.api.features() }.getOrDefault(false)
    }
    return can
}

/** A room that has just been opened for a film or an episode. */
private data class OpenedRoom(val code: String, val title: String, val position: Double)

/**
 * Opens a room for [itemId] and shows how others get in: the code and the link, on a TV
 * also as a QR code. The room starts where this account stopped watching.
 */
@Composable
fun ShareRoomDialog(app: LisekApp, itemId: String, onStart: (code: String, position: Double) -> Unit, onClose: () -> Unit) {
    val isTv = LocalDimens.current.isTv
    val context = LocalContext.current
    var opened by remember { mutableStateOf<OpenedRoom?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(itemId) {
        try {
            val seen = runCatching { app.api.watchStateOf(itemId) }.getOrNull()
            val position = seen?.takeIf { it.inProgress }?.positionSeconds ?: 0.0
            val code = app.api.openRoom(itemId, position)
            opened = OpenedRoom(code, runCatching { app.api.room(code).title }.getOrDefault(""), position)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = roomError(e)
        }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(opened != null) { runCatching { first.requestFocus() } }

    TogetherDialog(onClose) {
        val room = opened
        if (room == null) {
            Text(
                stringResource(error ?: R.string.together_opening),
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null) Tokens.Error else Tokens.TextMuted,
            )
            Buttons { LisekButton(stringResource(R.string.cancel), onClick = onClose, primary = false, modifier = Modifier.focusRequester(first)) }
            return@TogetherDialog
        }
        val link = app.api.absolute(Together.path(room.code)).orEmpty()
        if (room.title.isNotBlank()) Text(room.title, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.together_share), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextPrimary)
                Text(room.code, color = Tokens.Gold, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Text(link, style = MaterialTheme.typography.bodySmall, color = Tokens.TextBody)
            }
            if (isTv) QrCode(link, Modifier.size(150.dp))
        }
        Text(stringResource(R.string.together_how), style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted)
        Buttons {
            if (isTv) {
                LisekButton(stringResource(R.string.cancel), onClick = onClose, primary = false)
            } else {
                LisekButton(stringResource(R.string.together_send), onClick = { send(context, link) }, primary = false)
            }
            LisekButton(
                stringResource(R.string.together_start),
                onClick = { onStart(room.code, room.position) },
                modifier = Modifier.focusRequester(first),
            )
        }
    }
}

/** Asks for a room's code or link and finds the room. */
@Composable
fun JoinRoomDialog(app: LisekApp, onJoin: (Room) -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var typed by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }

    fun join() {
        if (busy) return
        val code = Together.normalizeCode(typed)
        if (code == null) {
            error = R.string.together_wrong_code
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                onJoin(app.api.room(code))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = roomError(e)
            } finally {
                busy = false
            }
        }
    }

    TogetherDialog(onClose) {
        Text(stringResource(R.string.together_ask_code), style = MaterialTheme.typography.bodyMedium, color = Tokens.TextPrimary)
        LisekTextField(
            value = typed,
            onValueChange = {
                typed = it
                error = null
            },
            label = stringResource(R.string.together_code),
            modifier = Modifier.fillMaxWidth().focusRequester(field),
            imeAction = ImeAction.Done,
            onDone = ::join,
        )
        error?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = Tokens.Error) }
        Buttons {
            LisekButton(stringResource(R.string.cancel), onClick = onClose, primary = false)
            LisekButton(stringResource(R.string.together_join), onClick = ::join, enabled = !busy)
        }
    }
}

@Composable
private fun TogetherDialog(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .border(1.dp, Tokens.Border, Tokens.RadiusLg)
                .background(Tokens.Surface, Tokens.RadiusLg)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.together_title), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
            content()
        }
    }
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) { content() }
}

private fun roomError(error: Exception): Int = when ((error as? ApiException)?.code) {
    "room_not_found" -> R.string.together_not_found
    "too_many_rooms" -> R.string.together_too_many
    else -> errorMessage(error)
}

private fun send(context: Context, link: String) {
    val text = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
    runCatching { context.startActivity(Intent.createChooser(text, null)) }
}
