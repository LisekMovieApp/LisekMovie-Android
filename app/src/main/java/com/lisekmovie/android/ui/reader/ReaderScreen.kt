package com.lisekmovie.android.ui.reader

import android.webkit.WebResourceResponse
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.SingletonImageLoader
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ComicInfo
import com.lisekmovie.android.data.EbookDetail
import com.lisekmovie.android.data.EbookFile
import com.lisekmovie.android.data.EbookProgressRequest
import com.lisekmovie.android.data.EpubBook
import com.lisekmovie.android.data.Locator
import com.lisekmovie.android.data.ReaderKind
import com.lisekmovie.android.data.TocEntry
import com.lisekmovie.android.ui.books.PlaceRow
import com.lisekmovie.android.ui.components.ErrorState
import com.lisekmovie.android.ui.components.IconAction
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.errorMessage
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

// The reader (web /ebook/[id]/read/[file], desktop apps/desktop/src/reader.rs): EPUB chapter by
// chapter, the server's cleaned HTML (FB2, HTML) and text in a WebView with the reader's own
// colours and size, and comics page by page. The place is saved on the server as it changes.

/** A book ready for the text reader. */
private sealed class TextDoc {
    abstract val sections: Int
    abstract val toc: List<TocEntry>
    abstract fun locator(section: Int, inside: Float): String
    abstract fun fraction(section: Int, inside: Float): Float

    class Epub(val book: EpubBook) : TextDoc() {
        override val sections get() = book.spine.size
        override val toc get() = book.toc
        override fun locator(section: Int, inside: Float) = book.locator(section)
        override fun fraction(section: Int, inside: Float) = book.weights.fraction(section, inside)
    }

    /** One HTML page (FB2 and HTML cleaned by the server, or text). */
    class Single(val body: String, override val toc: List<TocEntry>) : TextDoc() {
        override val sections get() = 1
        override fun locator(section: Int, inside: Float) = Locator.pos(inside)
        override fun fraction(section: Int, inside: Float) = inside
    }
}

private sealed class Opened {
    class Text(val detail: EbookDetail, val file: EbookFile, val doc: TextDoc) : Opened()
    class Comic(val detail: EbookDetail, val file: EbookFile, val info: ComicInfo) : Opened()
    class Failed(val error: Throwable) : Opened()
    data object Loading : Opened()
}

@Composable
fun ReaderScreen(app: LisekApp, bookId: String, fileId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    val opened by produceState<Opened>(Opened.Loading, attempt) {
        value = Opened.Loading
        value = try {
            val detail = app.api.ebook(bookId)
            val file = detail.files.firstOrNull { it.id == fileId } ?: throw IllegalStateException("file")
            when (file.kind) {
                ReaderKind.Comic -> Opened.Comic(detail, file, app.api.comic(file.id))
                ReaderKind.Html -> Opened.Text(detail, file, singleDoc(app.api.text(file.contentPath), html = true))
                ReaderKind.Text -> Opened.Text(detail, file, singleDoc(app.api.text(file.contentPath), html = false))
                else -> {
                    val target = BookCache.epub(context, file.id)
                    if (!target.exists()) app.api.download(if (file.kind == ReaderKind.Converted) file.convertedPath else file.contentPath, target)
                    BookCache.trim(target.parentFile)
                    val book = withContext(Dispatchers.IO) {
                        try {
                            EpubBook(target)
                        } catch (e: Exception) {
                            target.delete()
                            throw e
                        }
                    }
                    Opened.Text(detail, file, TextDoc.Epub(book))
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Opened.Failed(e)
        }
    }
    val shown = opened
    DisposableEffect(shown) {
        onDispose { ((shown as? Opened.Text)?.doc as? TextDoc.Epub)?.book?.close() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (val o = opened) {
            Opened.Loading -> Loading()
            is Opened.Failed -> ErrorState(stringResource(errorMessage(o.error)), { attempt++ })
            is Opened.Text -> TextReader(app, o.detail, o.file, o.doc, onClose)
            is Opened.Comic -> ComicReader(app, o.detail, o.file, o.info, onClose)
        }
    }
}

/** Saves the place a few seconds after it settles, and at once when leaving. */
private class PlaceSaver(private val app: LisekApp, private val bookId: String, private val fileId: String) {
    private var job: Job? = null
    private var saved: Pair<String, Float>? = null
    var pending: Pair<String, Float>? = null
        private set

    fun moved(scope: kotlinx.coroutines.CoroutineScope, locator: String, fraction: Float) {
        pending = locator to fraction
        job?.cancel()
        job = scope.launch {
            delay(3000)
            flush()
        }
    }

    suspend fun flush() {
        val p = pending ?: return
        if (p == saved) return
        runCatching { app.api.ebookProgress(bookId, EbookProgressRequest(fileId, p.first, p.second)) }.onSuccess { saved = p }
    }

    fun leave() {
        job?.cancel()
        app.appScope.launch { flush() }
    }
}

/** The server's HTML (or text) as one page, with ids on its headings for the contents. */
private fun singleDoc(content: String, html: Boolean): TextDoc.Single {
    if (!html) {
        val escaped = content.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return TextDoc.Single("<pre>$escaped</pre>", emptyList())
    }
    val start = content.indexOf("<body", ignoreCase = true).takeIf { it >= 0 }?.let { content.indexOf('>', it) + 1 } ?: 0
    val end = content.lastIndexOf("</body", ignoreCase = true).takeIf { it >= start } ?: content.length
    var n = 0
    val toc = mutableListOf<TocEntry>()
    val body = Regex("<h([1-3])\\b([^>]*)>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        .replace(content.substring(start, end)) { m ->
            val id = "lisek-toc-${n++}"
            val label = m.groupValues[3].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                .replace("&amp;", "&").replace("&nbsp;", " ")
            if (label.isNotEmpty()) toc += TocEntry(label.take(120), 0, id, m.groupValues[1].toInt() - 1)
            "<h${m.groupValues[1]} id=\"$id\"${m.groupValues[2]}>${m.groupValues[3]}</h${m.groupValues[1]}>"
        }
    return TextDoc.Single(body, toc)
}

private fun page(body: String, look: ReaderLook): String =
    "<!DOCTYPE html><html><head><meta charset=\"utf-8\"/>" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"/>" +
        "<style>${look.css()}</style></head><body>$body</body></html>"

/** Adds the reader's style to a chapter of an EPUB (XHTML or HTML). */
private fun styled(bytes: ByteArray, look: ReaderLook): ByteArray {
    val text = String(bytes, Charsets.UTF_8)
    val style = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"/><style>${look.css()}</style>"
    val head = text.indexOf("</head>", ignoreCase = true)
    val out = when {
        head >= 0 -> text.substring(0, head) + style + text.substring(head)
        else -> {
            val body = text.indexOf("<body", ignoreCase = true)
            if (body >= 0) text.substring(0, body) + "<head>$style</head>" + text.substring(body) else style + text
        }
    }
    return out.toByteArray(Charsets.UTF_8)
}

@Composable
private fun TextReader(app: LisekApp, detail: EbookDetail, file: EbookFile, doc: TextDoc, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var look by remember { mutableStateOf(ReaderLook.load(context)) }
    var menu by remember { mutableStateOf(false) }
    var contents by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(detail.annotations) }
    var highlighting by remember { mutableStateOf<TextPlace?>(null) }
    var section by remember { mutableIntStateOf(0) }
    var fraction by remember { mutableFloatStateOf(0f) }
    val saver = remember { PlaceSaver(app, detail.book.id, file.id) }
    val epub = (doc as? TextDoc.Epub)?.book
    val view = remember { BookView(context) }
    val pageMarks = remember { if (epub != null) PageMarks(view, context) else null }
    val menuFocus = remember { FocusRequester() }

    // Where to go once a chapter is loaded: a place in it, or an anchor (null: leave as is).
    var pendingInside by remember { mutableStateOf<Float?>(null) }
    var pendingAnchor by remember { mutableStateOf<String?>(null) }
    var pendingCfi by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }

    fun load(target: Int, inside: Float?, anchor: String? = null, cfi: String? = null) {
        ready = false
        section = target.coerceIn(0, doc.sections - 1)
        pendingInside = inside
        pendingAnchor = anchor
        pendingCfi = cfi
        if (epub != null) {
            view.loadUrl(BookView.BASE + epub.spine[section].path + (anchor?.let { "#$it" } ?: ""))
        } else {
            view.loadDataWithBaseURL(BookView.BASE, page((doc as TextDoc.Single).body, look), "text/html", "utf-8", null)
        }
    }

    fun place() {
        if (!ready) return
        val inside = view.inside()
        fraction = doc.fraction(section, inside)
        saver.moved(scope, doc.locator(section, inside), fraction)
    }

    LaunchedEffect(view) {
        view.serve = serve@{ request ->
            val book = epub ?: return@serve null
            if (request.url.host != BookView.HOST) return@serve null
            val path = request.url.path.orEmpty().trimStart('/')
            val bytes = runCatching { book.entry(path) }.getOrNull() ?: return@serve null
            val mime = EpubBook.mime(path)
            val body = if (mime.contains("html")) styled(bytes, look) else bytes
            val encoding = if (mime.startsWith("text") || mime.contains("xml")) "utf-8" else null
            WebResourceResponse(mime, encoding, 200, "OK", BookView.CHAPTER_HEADERS, ByteArrayInputStream(body))
        }
        view.onLink = { url ->
            val path = url.toUri().path.orEmpty().trimStart('/')
            epub?.sectionOf(path)?.let { s ->
                ready = false
                section = s
                pendingInside = null
                pendingAnchor = null
                pendingCfi = null
            }
        }
        view.onLoaded = {
            val inside = pendingInside
            val anchor = pendingAnchor
            val cfi = pendingCfi
            pageMarks?.install(marks)
            if (cfi != null) {
                pageMarks?.go(cfi)
            } else if (anchor != null && epub == null) {
                view.evaluateJavascript("var e=document.getElementById('$anchor');if(e)e.scrollIntoView();", null)
            } else if (inside != null) {
                view.scrollToInside(inside)
            }
            view.postDelayed({
                ready = true
                place()
            }, 800)
        }
        view.onMoved = { place() }
        view.onMenu = { menu = !menu }
        if (epub != null && pageMarks != null) {
            view.onHighlight = { pageMarks.selection(Locator.epubBase(epub.spineIndex(section))) { highlighting = it } }
        }
        view.onTurn = { forward ->
            if (forward && section < doc.sections - 1) load(section + 1, 0f)
            else if (!forward && section > 0) load(section - 1, 1f)
        }

        // The saved place: the same file's locator, else the fraction of the whole book.
        val progress = detail.progress?.takeIf { it.fileId == null || it.fileId == file.id }
        val saved = progress?.fraction ?: detail.book.fraction ?: 0f
        when {
            epub != null -> {
                val s = progress?.locator?.let(epub::sectionOfCfi) ?: epub.weights.locate(saved).first
                load(s, epub.weights.insideOf(s, saved) ?: 0f)
            }
            else -> load(0, progress?.locator?.let(Locator::parsePos) ?: saved)
        }
        view.requestFocus()
    }

    DisposableEffect(Unit) {
        onDispose {
            if (ready) {
                val inside = view.inside()
                saver.moved(app.appScope, doc.locator(section, inside), doc.fraction(section, inside))
            }
            saver.leave()
            view.destroy()
        }
    }

    fun restyle(change: ReaderLook) {
        look = change
        ReaderLook.save(context, change)
        val inside = view.inside()
        load(section, inside)
    }

    LaunchedEffect(marks) { if (ready) pageMarks?.show(marks) }

    /** The place on the screen, for a bookmark. */
    fun here(onResult: (TextPlace?) -> Unit) {
        val start = TextPlace(doc.locator(section, view.inside()), "${(fraction * 100).toInt()}%")
        if (epub == null || pageMarks == null) onResult(start)
        else pageMarks.here(Locator.epubBase(epub.spineIndex(section))) { onResult(it ?: start) }
    }

    LaunchedEffect(menu, contents, notes) {
        if (menu || contents || notes) runCatching { delay(100); menuFocus.requestFocus() } else view.requestFocus()
    }
    BackHandler(enabled = menu || contents || notes) {
        if (contents || notes) {
            contents = false
            notes = false
        } else {
            menu = false
        }
    }

    Box(Modifier.fillMaxSize().background(Color(look.theme.colors.first.toColorInt()))) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        if (menu && !contents && !notes) {
            ReaderBar(
                title = detail.book.title,
                status = "${(fraction * 100).toInt()}%",
                onClose = onClose,
                firstFocus = menuFocus,
            ) {
                if (doc.toc.isNotEmpty()) IconAction(R.drawable.ic_queue, stringResource(R.string.ebooks_contents), { contents = true })
                IconAction(R.drawable.ic_bookmark, stringResource(R.string.ebooks_annotations), { notes = true })
                LisekButton("A−", { restyle(look.copy(fontSize = (look.fontSize - 10).coerceAtLeast(ReaderLook.MIN_SIZE))) }, primary = false)
                LisekButton("A+", { restyle(look.copy(fontSize = (look.fontSize + 10).coerceAtMost(ReaderLook.MAX_SIZE))) }, primary = false)
                LisekButton(
                    stringResource(
                        when (look.theme) {
                            ReaderTheme.Dark -> R.string.ebooks_theme_dark
                            ReaderTheme.Sepia -> R.string.ebooks_theme_sepia
                            ReaderTheme.Light -> R.string.ebooks_theme_light
                        },
                    ),
                    { restyle(look.copy(theme = ReaderTheme.entries[(look.theme.ordinal + 1) % ReaderTheme.entries.size])) },
                    primary = false,
                )
                if (doc.sections > 1) {
                    LisekButton(stringResource(R.string.books_prev_chapter), { if (section > 0) load(section - 1, 0f) }, primary = false, enabled = section > 0)
                    LisekButton(stringResource(R.string.books_next_chapter), { if (section < doc.sections - 1) load(section + 1, 0f) }, primary = false, enabled = section < doc.sections - 1)
                }
            }
        }
        if (contents) {
            // Headings of a single page carry no place, so the list starts at the top.
            val current = if (epub != null) doc.toc.indexOfLast { it.section <= section }.coerceAtLeast(0) else 0
            Contents(doc.toc, current, menuFocus) { entry ->
                contents = false
                menu = false
                if (epub != null) load(entry.section, if (entry.anchor == null) 0f else null, entry.anchor)
                else view.evaluateJavascript("var e=document.getElementById('${entry.anchor}');if(e)e.scrollIntoView();", null)
            }
        }
        if (notes) {
            NotesPanel(
                app,
                detail.book.id,
                marks,
                { marks = it },
                // Text cannot be selected with a remote.
                hint = if (epub != null && !LocalDimens.current.isTv) stringResource(R.string.ebooks_highlight_hint) else null,
                focus = menuFocus,
                place = ::here,
                canOpen = { if (epub != null) epub.sectionOfCfi(it.locator) != null else Locator.parsePos(it.locator) != null },
            ) { mark ->
                notes = false
                menu = false
                if (epub != null) load(epub.sectionOfCfi(mark.locator) ?: section, null, cfi = mark.locator)
                else load(0, Locator.parsePos(mark.locator))
            }
        }
        highlighting?.let { place ->
            HighlightDialog(
                app,
                detail.book.id,
                place,
                onSaved = {
                    marks = marks + it
                    highlighting = null
                    view.clearSelection()
                },
                onDismiss = { highlighting = null },
            )
        }
    }
}

/** Title, back and the reader's buttons over the top of the page. */
@Composable
private fun ReaderBar(title: String, status: String, onClose: () -> Unit, firstFocus: FocusRequester, buttons: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xF5101010)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconAction(R.drawable.ic_back, stringResource(R.string.back), onClose, Modifier.focusRequester(firstFocus))
            Text(title, style = MaterialTheme.typography.titleMedium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(status, style = MaterialTheme.typography.bodyMedium, color = Tokens.TextMuted)
        }
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { buttons() }
    }
}

@Composable
private fun Contents(toc: List<TocEntry>, current: Int, focus: FocusRequester, onPick: (TocEntry) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
    Column(Modifier.fillMaxHeight().widthIn(max = 560.dp).fillMaxWidth().background(Color(0xFF101010)).padding(16.dp)) {
        Text(stringResource(R.string.ebooks_contents), style = MaterialTheme.typography.titleLarge, color = Tokens.TextPrimary, modifier = Modifier.padding(bottom = 8.dp))
        LazyColumn(state = list) {
            itemsIndexed(toc) { i, entry ->
                Box(Modifier.padding(start = (entry.depth * 16).dp).then(if (i == current) Modifier.focusRequester(focus) else Modifier)) {
                    PlaceRow(entry.label, "", current = i == current) { onPick(entry) }
                }
            }
        }
    }
}

// ---- comics ------------------------------------------------------------------------------

@Composable
private fun ComicReader(app: LisekApp, detail: EbookDetail, file: EbookFile, info: ComicInfo, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = info.pages.coerceAtLeast(1)
    val rtl = info.rightToLeft || detail.book.rightToLeft
    val saver = remember { PlaceSaver(app, detail.book.id, file.id) }
    val progress = detail.progress?.takeIf { it.fileId == null || it.fileId == file.id }
    var page by remember {
        mutableIntStateOf(
            (progress?.locator?.let(Locator::parsePage) ?: ((progress?.fraction ?: 0f) * pages).toInt()).coerceIn(0, pages - 1),
        )
    }
    var menu by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf(false) }
    var marks by remember { mutableStateOf(detail.annotations) }
    val focus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }

    fun go(to: Int) {
        val target = to.coerceIn(0, pages - 1)
        if (target == page) return
        page = target
        saver.moved(scope, Locator.page(page), (page + 1f) / pages)
    }
    fun step(right: Boolean) = go(page + if (right != rtl) 1 else -1)

    // The next page is fetched ahead, so turning is instant.
    LaunchedEffect(page) {
        listOf(page + 1, page - 1).filter { it in 0 until pages }.forEach { p ->
            app.api.absolute(file.pagePath(p))?.let { SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(it).build()) }
        }
    }
    LaunchedEffect(menu, notes) { if (menu) runCatching { delay(100); menuFocus.requestFocus() } else runCatching { focus.requestFocus() } }
    DisposableEffect(Unit) { onDispose { saver.leave() } }
    BackHandler(enabled = menu) { if (notes) notes = false else menu = false }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onKeyEvent { e ->
                if (menu || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionRight, Key.PageDown -> step(true).let { true }
                    Key.DirectionLeft, Key.PageUp -> step(false).let { true }
                    Key.DirectionCenter, Key.Enter, Key.Menu -> { menu = true; true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(rtl, pages) {
                detectTapGestures { offset ->
                    when {
                        offset.x < size.width / 3f -> step(false)
                        offset.x > size.width * 2 / 3f -> step(true)
                        else -> menu = !menu
                    }
                }
            },
    ) {
        AsyncImage(
            model = app.api.absolute(file.pagePath(page)),
            contentDescription = stringResource(R.string.ebooks_page, page + 1, pages),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        if (notes) {
            val label = stringResource(R.string.ebooks_page, page + 1, pages)
            NotesPanel(
                app,
                detail.book.id,
                marks,
                { marks = it },
                hint = null,
                focus = menuFocus,
                place = { it(TextPlace(Locator.page(page), label)) },
                canOpen = { Locator.parsePage(it.locator) != null },
            ) { mark ->
                notes = false
                menu = false
                Locator.parsePage(mark.locator)?.let(::go)
            }
        } else if (menu) {
            ReaderBar(detail.book.title, stringResource(R.string.ebooks_page, page + 1, pages), onClose, menuFocus) {
                IconAction(R.drawable.ic_bookmark, stringResource(R.string.ebooks_annotations), { notes = true })
                LisekButton(stringResource(R.string.ebooks_first_page), { go(0) }, primary = false, enabled = page > 0)
                LisekButton(stringResource(R.string.ebooks_prev_page), { go(page - 1) }, primary = false, enabled = page > 0)
                LisekButton(stringResource(R.string.ebooks_next_page), { go(page + 1) }, primary = false, enabled = page < pages - 1)
                LisekButton(stringResource(R.string.ebooks_last_page), { go(pages - 1) }, primary = false, enabled = page < pages - 1)
            }
        }
    }
}
