package com.lisekmovie.android.ui.reader

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.AnnotationRequest
import com.lisekmovie.android.data.ApiClient
import com.lisekmovie.android.data.EbookAnnotation
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.focusCard
import com.lisekmovie.android.ui.music.MusicDialog
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// Bookmarks, highlights and notes of the reader (web /ebook/[id]/read/[file]). They are kept on
// the server with the same locators as the web reader's, so they show on both.

/** Text at a place of the book: what is selected, or the first line on the screen. */
@Serializable
data class TextPlace(val locator: String = "", val quote: String = "")

/** Talks to res/raw/reader_marks.js in the page of an EPUB chapter. */
class PageMarks(private val view: BookView, context: Context) {
    private val script = context.resources.openRawResource(R.raw.reader_marks).bufferedReader().use { it.readText() }

    /** Once per loaded page: adds the script and draws the highlights. */
    fun install(marks: List<EbookAnnotation>) {
        view.evaluateJavascript(script, null)
        show(marks)
    }

    fun show(marks: List<EbookAnnotation>) {
        val list = ApiClient.json.encodeToString(marks.filter { it.kind == "highlight" })
        view.evaluateJavascript("window.lisekMarks&&lisekMarks.set($list)", null)
    }

    /** The selected text, or null. [base] is the CFI of the chapter in the spine, such as `/6/4`. */
    fun selection(base: String, onResult: (TextPlace?) -> Unit) =
        ask("lisekMarks.selection('$base',${AnnotationRequest.MAX_TEXT})", onResult)

    /** The first text on the screen. */
    fun here(base: String, onResult: (TextPlace?) -> Unit) = ask("lisekMarks.here('$base')", onResult)

    fun go(locator: String) {
        view.evaluateJavascript("window.lisekMarks&&lisekMarks.go(${ApiClient.json.encodeToString(locator)})", null)
    }

    private fun ask(call: String, onResult: (TextPlace?) -> Unit) {
        view.evaluateJavascript("window.lisekMarks?$call:null") { value ->
            val place = runCatching { ApiClient.json.decodeFromString<TextPlace?>(value ?: "null") }.getOrNull()
            onResult(place?.takeIf { it.locator.isNotEmpty() })
        }
    }
}

private val Circle = RoundedCornerShape(50)

/** The server's highlight colours, as the web reader shows them. */
private val MARK_COLORS = listOf(
    Triple("yellow", Color(0xFFFACC15), R.string.ebooks_color_yellow),
    Triple("green", Color(0xFF4ADE80), R.string.ebooks_color_green),
    Triple("blue", Color(0xFF60A5FA), R.string.ebooks_color_blue),
    Triple("pink", Color(0xFFF472B6), R.string.ebooks_color_pink),
)

/** Saves the selected text: an optional note, then a colour. It stays open when saving fails. */
@Composable
fun HighlightDialog(app: LisekApp, bookId: String, place: TextPlace, onSaved: (EbookAnnotation) -> Unit, onDismiss: () -> Unit) {
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun save(color: String) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                onSaved(app.api.addAnnotation(bookId, AnnotationRequest("highlight", place.locator, place.quote, note.trim().ifEmpty { null }, color)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    MusicDialog(stringResource(R.string.ebooks_highlight), onDismiss) {
        Text(
            place.quote,
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = Tokens.TextBody,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        LisekTextField(
            note,
            { note = it.take(AnnotationRequest.MAX_TEXT) },
            stringResource(R.string.ebooks_note_optional),
            Modifier.fillMaxWidth(),
            imeAction = ImeAction.Done,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            MARK_COLORS.forEach { (id, color, label) ->
                val name = stringResource(label)
                Box(
                    Modifier
                        .size(44.dp)
                        .semantics { contentDescription = name }
                        .focusCard({ save(id) }, shape = Circle)
                        .background(color, Circle)
                        .border(1.dp, Tokens.White25, Circle),
                )
            }
        }
        LisekButton(stringResource(R.string.cancel), onDismiss, primary = false)
        if (failed) Text(stringResource(R.string.save_failed), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * The account's bookmarks and notes in this book, and "Add bookmark" at the current place.
 * [place] answers with that place; [canOpen] is false for places in another file of the book.
 */
@Composable
fun NotesPanel(
    app: LisekApp,
    bookId: String,
    marks: List<EbookAnnotation>,
    onChange: (List<EbookAnnotation>) -> Unit,
    hint: String?,
    focus: FocusRequester,
    place: (onResult: (TextPlace?) -> Unit) -> Unit,
    canOpen: (EbookAnnotation) -> Boolean,
    onOpen: (EbookAnnotation) -> Unit,
) {
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun change(action: suspend () -> List<EbookAnnotation>) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                onChange(action())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    fun addBookmark() = place { here ->
        if (here == null) {
            failed = true
        } else {
            change {
                val request = AnnotationRequest("bookmark", here.locator, here.quote.ifEmpty { null }, note.trim().ifEmpty { null })
                val added = app.api.addAnnotation(bookId, request)
                note = ""
                marks + added
            }
        }
    }

    Column(
        Modifier.fillMaxHeight().widthIn(max = 560.dp).fillMaxWidth().background(Color(0xFF101010)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.ebooks_annotations), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary)
        LisekButton(
            stringResource(R.string.ebooks_add_bookmark),
            ::addBookmark,
            icon = R.drawable.ic_bookmark,
            modifier = Modifier.focusRequester(focus),
        )
        LisekTextField(
            note,
            { note = it.take(AnnotationRequest.MAX_TEXT) },
            stringResource(R.string.ebooks_note_optional),
            Modifier.fillMaxWidth(),
            imeAction = ImeAction.Done,
        )
        if (failed) Text(stringResource(R.string.save_failed), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium)
        if (hint != null) Text(hint, color = Tokens.TextMuted, style = MaterialTheme.typography.bodySmall)
        if (marks.isEmpty()) {
            Text(stringResource(R.string.ebooks_no_annotations), color = Tokens.TextMuted, style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(marks, key = { it.id }) { mark ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        (if (canOpen(mark)) Modifier.focusCard({ onOpen(mark) }, focusScale = 1f) else Modifier)
                            .weight(1f)
                            .background(Tokens.Base)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MARK_COLORS.firstOrNull { it.first == mark.color }?.let { Box(Modifier.size(10.dp).background(it.second, Circle)) }
                            Text(stringResource(mark.kindLabel), style = MaterialTheme.typography.bodySmall, color = Tokens.Gold)
                        }
                        mark.quote?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                fontStyle = FontStyle.Italic,
                                color = Tokens.TextBody,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        mark.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextPrimary) }
                    }
                    IconAction(R.drawable.ic_trash, stringResource(R.string.ebooks_delete_annotation), {
                        change {
                            app.api.deleteAnnotation(mark.id)
                            marks - mark
                        }
                    })
                }
            }
        }
    }
}

private val EbookAnnotation.kindLabel: Int
    get() = when (kind) {
        "highlight" -> R.string.ebooks_kind_highlight
        "note" -> R.string.ebooks_kind_note
        else -> R.string.ebooks_kind_bookmark
    }
