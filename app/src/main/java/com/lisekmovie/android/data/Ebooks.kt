package com.lisekmovie.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

// E-books and comics (`/api/ebooks/*`, desktop crates/lisek-core/src/reader.rs).
//
// Positions are stored the way the web and desktop readers do, so a book continues
// on any of them:
// - EPUB: a CFI. This app writes `epubcfi(/6/N!/4)`, the start of the N-th spine item;
//   it reads the spine step of any CFI and the saved fraction inside that chapter.
// - HTML and text: `pos:0.12345`, the fraction of the whole text.
// - Comics: `page:N` (1-based).

/** A book of an e-book library (`EbookRow`). */
@Serializable
data class Ebook(
    val id: String = "",
    @SerialName("library_id") val libraryId: String = "",
    val title: String = "",
    val author: String? = null,
    val series: String? = null,
    @SerialName("series_index") val seriesIndex: Double? = null,
    val year: Int? = null,
    val genre: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val language: String? = null,
    val formats: List<String> = emptyList(),
    @SerialName("has_cover") val hasCover: Boolean = false,
    val fraction: Float? = null,
    val finished: Boolean = false,
    @SerialName("right_to_left") val rightToLeft: Boolean = false,
    @SerialName("default_file_id") val defaultFileId: String? = null,
) {
    val coverPath: String? get() = if (hasCover) "/api/ebooks/books/$id/cover" else null
    val progress: Float get() = if (finished) 1f else (fraction ?: 0f).coerceIn(0f, 1f)
    val inProgress: Boolean get() = !finished && (fraction ?: 0f) > 0f
}

/** One format of a book and how this app opens it. */
@Serializable
data class EbookFile(
    val id: String = "",
    val format: String = "",
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("page_count") val pageCount: Int? = null,
    val name: String = "",
    /** `epub`, `pdf`, `comic`, `html`, `text`, `convert` or `download`. */
    val reader: String = "",
    /** For `convert`: the server can make an EPUB (or a PDF for DJVU). */
    val convertible: Boolean = false,
) {
    val kind: ReaderKind
        get() = when (reader) {
            "epub" -> ReaderKind.Epub
            "html" -> ReaderKind.Html
            "text" -> ReaderKind.Text
            "comic" -> ReaderKind.Comic
            "pdf" -> ReaderKind.External
            "convert" -> if (convertible) ReaderKind.Converted else ReaderKind.External
            else -> ReaderKind.External
        }

    val contentPath: String get() = "/api/ebooks/files/$id/content"
    val convertedPath: String get() = "/api/ebooks/files/$id/epub"
    val downloadPath: String get() = "/api/ebooks/files/$id/download"
    fun pagePath(page: Int): String = "/api/ebooks/files/$id/page/$page"
}

enum class ReaderKind {
    Epub,
    Html,
    Text,
    Comic,

    /** Converted to EPUB by the server first. */
    Converted,

    /** PDF and anything else: the system's viewer. */
    External,
}

@Serializable
data class EbookProgress(
    @SerialName("file_id") val fileId: String? = null,
    val locator: String = "",
    val fraction: Float = 0f,
    val finished: Boolean = false,
)

@Serializable
data class EbookDetail(
    val book: Ebook = Ebook(),
    val files: List<EbookFile> = emptyList(),
    val progress: EbookProgress? = null,
    val annotations: List<EbookAnnotation> = emptyList(),
) {
    /** The file to open: the last one read, the chosen default, else the first readable one. */
    fun preferredFile(): EbookFile? =
        files.firstOrNull { it.id == progress?.fileId }
            ?: files.firstOrNull { it.id == book.defaultFileId }
            ?: files.firstOrNull { it.kind != ReaderKind.External }
            ?: files.firstOrNull()
}

/** A bookmark, highlight or note of this account in a book. */
@Serializable
data class EbookAnnotation(
    val id: String = "",
    /** `bookmark`, `highlight` or `note`. */
    val kind: String = "",
    val locator: String = "",
    val quote: String? = null,
    val note: String? = null,
    /** `yellow`, `green`, `blue` or `pink`. */
    val color: String? = null,
)

/** `POST /api/ebooks/books/{id}/annotations`. */
@Serializable
data class AnnotationRequest(
    val kind: String,
    val locator: String,
    val quote: String? = null,
    val note: String? = null,
    val color: String? = null,
) {
    companion object {
        /** Longest quote and note the server takes. */
        const val MAX_TEXT = 4000
    }
}

@Serializable
data class ComicInfo(val pages: Int = 0, @SerialName("right_to_left") val rightToLeft: Boolean = false)

/** `PUT /api/ebooks/books/{id}/progress`. */
@Serializable
data class EbookProgressRequest(
    @SerialName("file_id") val fileId: String?,
    val locator: String,
    val fraction: Float,
    val finished: Boolean? = null,
)

/** Filters of an e-book library (`?filter=`). */
enum class EbookFilter(val value: String?) { All(null), InProgress("in_progress"), Unread("unread"), Finished("finished") }

/** Sorts of an e-book library (`?sort=`). */
enum class EbookSort(val value: String) { Title("title"), Author("author"), Series("series"), Recent("recent"), Read("read") }

// ---- locators ------------------------------------------------------------------------

object Locator {
    /** The CFI saved for the start of spine item [index] (0-based). */
    fun epub(index: Int): String = "epubcfi(${epubBase(index)}!/4)"

    /** The steps of spine item [index] in a CFI. */
    fun epubBase(index: Int): String = "/6/${(index + 1) * 2}"

    /** The spine item of a CFI such as `epubcfi(/6/14[ch05]!/4/2/1:0)`. */
    fun spineIndex(cfi: String): Int? {
        val inner = cfi.removePrefix("epubcfi(").takeIf { it != cfi }?.removeSuffix(")") ?: return null
        val steps = inner.substringBefore('!').split('/').filter { it.isNotEmpty() }
        if (steps.firstOrNull() != "6") return null
        val n = steps.getOrNull(1)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: return null
        return if (n >= 2 && n % 2 == 0) n / 2 - 1 else null
    }

    fun pos(fraction: Float): String = "pos:" + String.format(Locale.ROOT, "%.5f", fraction.coerceIn(0f, 1f))

    fun parsePos(locator: String): Float? =
        locator.removePrefix("pos:").takeIf { it != locator }?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

    /** `page:12` (1-based) for comics. */
    fun page(page: Int): String = "page:${page + 1}"

    /** The 0-based page of a `page:N` locator. */
    fun parsePage(locator: String): Int? =
        locator.removePrefix("page:").takeIf { it != locator }?.toIntOrNull()?.let { (it - 1).coerceAtLeast(0) }
}

/**
 * Sections weighted by size, to turn a place in one section into a fraction of the
 * whole book and back (desktop `Document::fraction` / `locate` / `inside_of`).
 */
class SectionWeights(sizes: List<Long>) {
    private val sizes = sizes.map { it.coerceAtLeast(1) }
    private val starts = this.sizes.runningFold(0L) { acc, s -> acc + s }.dropLast(1)
    private val total = this.sizes.sum().coerceAtLeast(1)

    fun fraction(section: Int, inside: Float): Float {
        val start = starts.getOrNull(section) ?: return 1f
        return ((start + sizes[section] * inside.coerceIn(0f, 1f)) / total).coerceIn(0f, 1f)
    }

    /** The place in [section] of a whole-book [fraction], when the fraction falls in it. */
    fun insideOf(section: Int, fraction: Float): Float? {
        val start = starts.getOrNull(section) ?: return null
        val inside = (fraction.coerceIn(0f, 1f) * total - start) / sizes[section]
        return if (inside in -0.02f..1.02f) inside.coerceIn(0f, 1f) else null
    }

    fun locate(fraction: Float): Pair<Int, Float> {
        if (sizes.isEmpty()) return 0 to 0f
        val at = (fraction.coerceIn(0f, 1f) * total).toLong()
        val index = starts.indexOfLast { it <= at }.coerceIn(0, sizes.size - 1)
        return index to ((at - starts[index]).toFloat() / sizes[index]).coerceIn(0f, 1f)
    }
}

// ---- EPUB --------------------------------------------------------------------------------

/** A table-of-contents entry: a spine [section] (and an anchor in it). */
data class TocEntry(val label: String, val section: Int, val anchor: String?, val depth: Int)

/** One chapter: its path in the zip and its spine position (counting every itemref, for CFIs). */
data class SpineItem(val path: String, val spineIndex: Int, val size: Long)

/**
 * An EPUB opened from a file: its reading order and table of contents. Chapters are
 * shown by a WebView, which asks for each file inside the zip through [entry].
 */
class EpubBook(file: File) : AutoCloseable {
    private val zip = ZipFile(file)
    val title: String?
    val spine: List<SpineItem>
    val toc: List<TocEntry>
    val weights: SectionWeights

    init {
        val container = xml(entry("META-INF/container.xml") ?: throw IllegalArgumentException("not an EPUB"))
        val opfPath = container.elements("rootfile").firstOrNull()?.getAttribute("full-path")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("not an EPUB")
        val opf = xml(entry(opfPath) ?: throw IllegalArgumentException("not an EPUB"))
        val base = opfPath.substringBeforeLast('/', "")
        title = opf.elements("title").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }

        data class Item(val path: String, val type: String, val properties: String)
        val manifest = opf.elements("item").associate { e ->
            e.getAttribute("id") to Item(resolve(base, e.getAttribute("href")), e.getAttribute("media-type"), e.getAttribute("properties"))
        }
        val spineElement = opf.elements("spine").firstOrNull()
        spine = opf.elements("itemref").mapIndexedNotNull { position, ref ->
            val item = manifest[ref.getAttribute("idref")] ?: return@mapIndexedNotNull null
            if (!item.type.contains("html") && !item.path.endsWith("html", ignoreCase = true)) return@mapIndexedNotNull null
            val size = zip.getEntry(item.path)?.size ?: return@mapIndexedNotNull null
            SpineItem(item.path, position, size)
        }
        if (spine.isEmpty()) throw IllegalArgumentException("no chapters")
        weights = SectionWeights(spine.map { it.size })

        val sections = spine.withIndex().associate { (i, s) -> s.path to i }
        fun target(path: String, href: String): Pair<Int, String?>? {
            val full = resolve(path.substringBeforeLast('/', ""), href.substringBefore('#'))
            val section = sections[full] ?: return null
            return section to href.substringAfter('#', "").takeIf { it.isNotEmpty() }
        }
        val nav = manifest.values.firstOrNull { it.properties.split(' ').contains("nav") }
        val ncx = manifest[spineElement?.getAttribute("toc").orEmpty()] ?: manifest.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
        val fromNav = nav?.let { n -> runCatching { navToc(n.path, ::target) }.getOrNull() }.orEmpty()
        toc = fromNav.ifEmpty { ncx?.let { n -> runCatching { ncxToc(n.path, ::target) }.getOrNull() }.orEmpty() }
    }

    /** EPUB 3: the `<nav epub:type="toc">` list. */
    private fun navToc(path: String, target: (String, String) -> Pair<Int, String?>?): List<TocEntry> {
        val doc = xml(entry(path) ?: return emptyList())
        val navs = doc.elements("nav")
        val list = navs.firstOrNull { it.getAttribute("epub:type") == "toc" || it.getAttributeNS(OPS, "type") == "toc" }
            ?: navs.firstOrNull() ?: return emptyList()
        val out = mutableListOf<TocEntry>()
        fun walk(ol: Element, depth: Int) {
            for (li in ol.children("li")) {
                val a = li.children("a").firstOrNull() ?: li.children("span").firstOrNull()
                val label = a?.textContent?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                val found = target(path, a?.getAttribute("href").orEmpty())
                if (found != null && label.isNotEmpty()) out.add(TocEntry(label, found.first, found.second, depth))
                for (child in li.children("ol")) walk(child, depth + 1)
            }
        }
        for (ol in list.children("ol")) walk(ol, 0)
        return out
    }

    /** EPUB 2: the NCX `navMap`. */
    private fun ncxToc(path: String, target: (String, String) -> Pair<Int, String?>?): List<TocEntry> {
        val doc = xml(entry(path) ?: return emptyList())
        val out = mutableListOf<TocEntry>()
        fun walk(parent: Element, depth: Int) {
            for (point in parent.children("navPoint")) {
                val label = point.children("navLabel").firstOrNull()?.textContent?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                val found = target(path, point.children("content").firstOrNull()?.getAttribute("src").orEmpty())
                if (found != null && label.isNotEmpty()) out.add(TocEntry(label, found.first, found.second, depth))
                walk(point, depth + 1)
            }
        }
        doc.elements("navMap").firstOrNull()?.let { walk(it, 0) }
        return out
    }
    /** Bytes of a file inside the book, or null. */
    fun entry(path: String): ByteArray? {
        val e = zip.getEntry(path) ?: return null
        if (e.isDirectory || e.size > MAX_ENTRY) return null
        return zip.getInputStream(e).use { it.readBytes() }
    }

    /** The section of a CFI: the last one at or before its spine step. */
    fun sectionOfCfi(cfi: String): Int? {
        val step = Locator.spineIndex(cfi) ?: return null
        return spine.indexOfLast { it.spineIndex <= step }.coerceAtLeast(0)
    }

    /** The place of a section in the spine as CFIs count it. */
    fun spineIndex(section: Int): Int = spine.getOrNull(section)?.spineIndex ?: section

    fun locator(section: Int): String = Locator.epub(spineIndex(section))

    /** The section of a path inside the book (a link followed in a chapter). */
    fun sectionOf(path: String): Int? = spine.indexOfFirst { it.path == path }.takeIf { it >= 0 }

    override fun close() = zip.close()

    companion object {
        private const val OPS = "http://www.idpf.org/2007/ops"
        private const val MAX_ENTRY = 32L * 1024 * 1024

        /** A path inside the zip: [href] relative to the folder [base]. */
        fun resolve(base: String, href: String): String {
            val decoded = runCatching { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)
            val parts = ArrayDeque<String>()
            if (!decoded.startsWith("/")) base.split('/').filter { it.isNotEmpty() }.forEach(parts::addLast)
            decoded.split('/').forEach { p ->
                when (p) {
                    "", "." -> Unit
                    ".." -> parts.removeLastOrNull()
                    else -> parts.addLast(p)
                }
            }
            return parts.joinToString("/")
        }

        /** MIME type for a file inside the book. */
        fun mime(path: String): String = when (path.substringAfterLast('.').lowercase(Locale.ROOT)) {
            "xhtml", "xht" -> "application/xhtml+xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "webp" -> "image/webp"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }

        private fun xml(bytes: ByteArray): Element {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            // Books often use HTML entities (&nbsp;) without declaring them: turn them into numbers.
            val text = String(bytes, Charsets.UTF_8)
                .replace(Regex("<!DOCTYPE[^>\\[]*(\\[[^]]*])?>", RegexOption.IGNORE_CASE), "")
                .replace(Regex("&(nbsp|shy|mdash|ndash|hellip|laquo|raquo|copy|rsquo|lsquo|rdquo|ldquo);")) { m ->
                    "&#" + ENTITIES.getValue(m.groupValues[1]) + ";"
                }
            return factory.newDocumentBuilder().parse(text.byteInputStream()).documentElement
        }

        private val ENTITIES = mapOf(
            "nbsp" to 160, "shy" to 173, "mdash" to 8212, "ndash" to 8211, "hellip" to 8230, "laquo" to 171, "raquo" to 187,
            "copy" to 169, "rsquo" to 8217, "lsquo" to 8216, "rdquo" to 8221, "ldquo" to 8220,
        )

        /** Descendants with this local name, in document order. */
        private fun Element.elements(name: String): List<Element> {
            val list = getElementsByTagNameNS("*", name)
            return (0 until list.length).map { list.item(it) as Element }
        }

        private fun Element.children(name: String): List<Element> {
            val nodes = childNodes
            return (0 until nodes.length).map { nodes.item(it) }
                .filter { it.nodeType == Node.ELEMENT_NODE && (it.localName ?: it.nodeName) == name }
                .map { it as Element }
        }
    }
}
