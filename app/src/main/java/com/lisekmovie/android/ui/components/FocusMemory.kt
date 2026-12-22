package com.lisekmovie.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.lisekmovie.android.ui.theme.LocalDimens

/**
 * The card a page had the D-pad focus on. Pages are thrown away while another one is
 * open; on the way back the card with the same key takes the focus again.
 */
class FocusMemory internal constructor(saved: String?, private val save: (String?) -> Unit) {
    /** The card that should take the focus back; null when none (left). */
    var wanted by mutableStateOf(saved)
        private set

    internal fun focused(key: String) {
        wanted = null
        save(key)
    }

    /** Something else takes the focus of this page. */
    fun forget() {
        wanted = null
        save(null)
    }

    internal fun giveUp() {
        wanted = null
    }
}

val LocalFocusMemory = staticCompositionLocalOf<FocusMemory?> { null }

/** Tells cards of the same film in two rows apart. */
val LocalRowKey = compositionLocalOf { "" }

/** Wraps a page (one back stack entry) whose cards take the focus back. Only on a TV. */
@Composable
fun RememberFocus(content: @Composable () -> Unit) {
    if (!LocalDimens.current.isTv) return content()
    var saved by rememberSaveable { mutableStateOf<String?>(null) }
    val memory = remember { FocusMemory(saved) { saved = it } }
    CompositionLocalProvider(LocalFocusMemory provides memory, content = content)
}

/** Marks a card for [RememberFocus]; [id] is unique in its row. */
@Composable
internal fun Modifier.returnFocus(id: String?): Modifier {
    val memory = LocalFocusMemory.current ?: return this
    if (id == null) return this
    val key = LocalRowKey.current + "/" + id
    val requester = remember { FocusRequester() }
    if (memory.wanted == key) {
        LaunchedEffect(key) {
            // The card can be asked only once it is laid out.
            repeat(TRIES) {
                withFrameNanos { }
                if (memory.wanted != key) return@LaunchedEffect
                runCatching { requester.requestFocus() }
            }
            memory.giveUp()
        }
    }
    return focusRequester(requester).onFocusChanged { if (it.hasFocus) memory.focused(key) }
}

private const val TRIES = 30
