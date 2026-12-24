package com.lisekmovie.android.ui.components

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import android.content.res.Configuration
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/**
 * Text input in the web panel's style: dark fill, neutral border, gold when focused.
 *
 * On TV a focused field does not open the on-screen keyboard by itself (it would cover the
 * form while the user only moves through it with the D-pad). The field stays read-only until
 * OK is pressed on it, it is tapped or clicked, or a hardware key is typed; then it edits and
 * the keyboard opens. Leaving the field makes it read-only again.
 */
@Composable
fun LisekTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onDone: () -> Unit = {},
    /** More than 1: a multi-line field at least this many lines high. */
    lines: Int = 1,
) {
    val tv = LocalDimens.current.isTv
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var editing by remember { mutableStateOf(!tv) }
    // OK must be pressed on this field: a key-up left over from the previous screen does not count.
    var okDown by remember { mutableStateOf(false) }
    // With a hardware keyboard attached (e.g. the emulator on a laptop) the on-screen keyboard
    // only gets in the way: it covers the buttons and takes Enter. It is shown then only when
    // editing starts with OK on the remote.
    val configuration = LocalConfiguration.current
    val hardwareKeyboard = configuration.keyboard == Configuration.KEYBOARD_QWERTY &&
        configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    var softKeyboard by remember { mutableStateOf(true) }
    LaunchedEffect(editing, softKeyboard, hardwareKeyboard) {
        if (tv && editing && hardwareKeyboard && !softKeyboard) {
            // The text field opens the keyboard as its input session starts: hide it after that.
            delay(150)
            keyboard?.hide()
        }
    }
    // The field turns editable only on the next frame, and value only updates then too. Keys
    // typed fast before that are added here, so the first letters are not lost or overwritten.
    val pending = remember { PendingText() }
    SideEffect {
        pending.text = value
        pending.editable = editing
    }
    val tvModifier = if (!tv) Modifier else Modifier
        // A tap or mouse click edits right away, as on a phone. The Initial pass sees the press
        // before the text field handles it, so the field is already editable for that click.
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!editing) {
                    softKeyboard = !hardwareKeyboard
                    editing = true
                    if (softKeyboard) keyboard?.show()
                }
            }
        }
        .onFocusChanged {
            if (!it.isFocused) {
                editing = false
                okDown = false
            }
        }
        .onPreviewKeyEvent { event ->
            val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
            // A single-line field eats Up/Down as cursor moves, so the D-pad could never leave it.
            val vertical = when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> null
            }
            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
            when {
                vertical != null -> {
                    if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(vertical)
                    true
                }
                // To a button beside the field; a password has no letters to go back to.
                event.key == Key.DirectionRight && (!editing || password) ->
                    event.type == KeyEventType.KeyDown && focusManager.moveFocus(FocusDirection.Right)
                // Enter on a hardware keyboard acts like the keyboard's action key: next field,
                // or submit (Done/Go). Without this it did nothing in a single-line field.
                editing && enter -> {
                    if (event.type == KeyEventType.KeyUp) {
                        if (imeAction == ImeAction.Next) focusManager.moveFocus(FocusDirection.Down) else onDone()
                    }
                    true
                }
                editing && !pending.editable && event.type == KeyEventType.KeyDown &&
                    event.utf16CodePoint > 0 && event.nativeKeyEvent.isPrintingKey -> {
                    pending.text += event.utf16CodePoint.toChar()
                    onValueChange(pending.text)
                    true
                }
                editing -> false
                // Until OK starts editing, Left/Right move to the next control (such as Save beside
                // the field) instead of moving the cursor in text that cannot be changed yet.
                event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> {
                    if (event.type == KeyEventType.KeyDown) {
                        focusManager.moveFocus(if (event.key == Key.DirectionLeft) FocusDirection.Left else FocusDirection.Right)
                    }
                    true
                }
                // Shortcuts such as Ctrl+V are not typed characters: they only start editing
                // (the shortcut itself then works once the field is editable).
                !ok && event.type == KeyEventType.KeyDown &&
                    (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) -> {
                    softKeyboard = false
                    editing = true
                    false
                }
                // Typing on a hardware keyboard (or the emulator's) starts editing with that character.
                !ok && event.type == KeyEventType.KeyDown && event.utf16CodePoint > 0 &&
                    event.nativeKeyEvent.isPrintingKey -> {
                    softKeyboard = false
                    editing = true
                    pending.text += event.utf16CodePoint.toChar()
                    onValueChange(pending.text)
                    true
                }
                !ok -> false
                event.type == KeyEventType.KeyDown -> { okDown = true; true }
                event.type == KeyEventType.KeyUp && okDown -> {
                    okDown = false
                    softKeyboard = true
                    editing = true
                    keyboard?.show()
                    true
                }
                else -> false
            }
        }
    // Text that did not come from the field itself (the keys above, a value set by the caller)
    // puts the cursor at its end: left where it was, the next letters would land before that text.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    OutlinedTextField(
        value = if (field.text == value) field else TextFieldValue(value, TextRange(value.length)),
        onValueChange = {
            field = it
            if (it.text != value) onValueChange(it.text)
        },
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = Tokens.TextSubtle) } },
        singleLine = lines <= 1,
        minLines = lines,
        readOnly = !editing,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboardType,
            imeAction = imeAction,
            autoCorrectEnabled = false,
        ),
        // The TV keyboard covers the lower half of the screen and does not resize the page,
        // so its action key closes it there: Next moves on, Done/Go submit with the buttons in view.
        keyboardActions = KeyboardActions(
            onNext = {
                if (tv) keyboard?.hide()
                focusManager.moveFocus(FocusDirection.Down)
            },
            onDone = {
                if (tv) keyboard?.hide()
                onDone()
            },
            onGo = {
                if (tv) keyboard?.hide()
                onDone()
            },
        ),
        shape = Tokens.RadiusMd,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Tokens.Gold,
            unfocusedBorderColor = Tokens.Border,
            focusedLabelColor = Tokens.Gold,
            unfocusedLabelColor = Tokens.TextBody,
            cursorColor = Tokens.Gold,
            focusedContainerColor = Tokens.SurfaceSunken,
            unfocusedContainerColor = Tokens.SurfaceSunken,
        ),
        modifier = modifier.then(tvModifier),
    )
}

/** Text typed while the field is still read-only; see [pending] in the field. */
private class PendingText {
    var text = ""
    var editable = false
}
