package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EbooksTest {
    @Test
    fun locatorsMatchDesktopAndWeb() {
        assertEquals("epubcfi(/6/2!/4)", Locator.epub(0))
        assertEquals("epubcfi(/6/4!/4)", Locator.epub(1))
        assertEquals("/6/4", Locator.epubBase(1))
        assertEquals(1, Locator.spineIndex("epubcfi(${Locator.epubBase(1)}!/4,/12/1:6,/14/1:66)"))
        assertEquals(6, Locator.spineIndex("epubcfi(/6/14[ch05]!/4/2/1:0)"))
        assertEquals(1, Locator.spineIndex(Locator.epub(1)))
        assertNull(Locator.spineIndex("epubcfi(/4/2!/4)"))
        assertNull(Locator.spineIndex("pos:0.5"))
        assertEquals("pos:0.50000", Locator.pos(0.5f))
        assertEquals(0.25f, Locator.parsePos("pos:0.25000"))
        assertNull(Locator.parsePos("page:3"))
        assertEquals("page:1", Locator.page(0))
        assertEquals(11, Locator.parsePage("page:12"))
        assertEquals(0, Locator.parsePage("page:0"))
    }

    @Test
    fun sectionWeights() {
        val w = SectionWeights(listOf(100, 300))
        assertEquals(0.25f, w.fraction(1, 0f), 0.0001f)
        assertEquals(0.625f, w.fraction(1, 0.5f), 0.0001f)
        assertEquals(1 to 0.5f, w.locate(0.625f))
        assertEquals(0.5f, w.insideOf(1, 0.625f)!!, 0.0001f)
        // A fraction far outside the section is not used for it.
        assertNull(w.insideOf(0, 0.9f))
    }

    @Test
    fun resolvesPaths() {
        assertEquals("OEBPS/text/c1.xhtml", EpubBook.resolve("OEBPS", "text/c1.xhtml"))
        assertEquals("OEBPS/img/a b.jpg", EpubBook.resolve("OEBPS/text", "../img/a%20b.jpg"))
        assertEquals("c1.xhtml", EpubBook.resolve("", "c1.xhtml"))
    }

    @Test
    fun readsEpub3SpineAndNav() {
        val file = epub(
            "OEBPS/content.opf" to """<?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Lisek</dc:title></metadata>
                <manifest>
                  <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                  <item id="cover" href="cover.jpg" media-type="image/jpeg"/>
                  <item id="c1" href="text/c1.xhtml" media-type="application/xhtml+xml"/>
                  <item id="c2" href="text/c2.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine><itemref idref="cover"/><itemref idref="c1"/><itemref idref="c2"/></spine>
                </package>""",
            "OEBPS/nav.xhtml" to """<?xml version="1.0"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
                <nav epub:type="toc"><ol>
                  <li><a href="text/c1.xhtml">Rozdział&nbsp;1</a><ol><li><a href="text/c1.xhtml#s2">Część 2</a></li></ol></li>
                  <li><a href="text/c2.xhtml">Rozdział 2</a></li>
                </ol></nav></body></html>""",
            "OEBPS/text/c1.xhtml" to "<html><body><p>Jeden</p></body></html>",
            "OEBPS/text/c2.xhtml" to "<html><body><p>Dwa dwa dwa</p></body></html>",
        )
        EpubBook(file).use { book ->
            assertEquals("Lisek", book.title)
            // The picture itemref is skipped, but CFIs still count it.
            assertEquals(listOf("OEBPS/text/c1.xhtml", "OEBPS/text/c2.xhtml"), book.spine.map { it.path })
            assertEquals("epubcfi(/6/4!/4)", book.locator(0))
            assertEquals(1, book.sectionOfCfi("epubcfi(/6/6!/4/2/1:0)"))
            assertEquals(0, book.sectionOfCfi("epubcfi(/6/2!/4)"))
            assertEquals(
                listOf(TocEntry("Rozdział 1", 0, null, 0), TocEntry("Część 2", 0, "s2", 1), TocEntry("Rozdział 2", 1, null, 0)),
                book.toc,
            )
            assertEquals(1, book.sectionOf("OEBPS/text/c2.xhtml"))
        }
    }

    @Test
    fun readsEpub2Ncx() {
        val file = epub(
            "content.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata/>
                <manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="a" href="a.html" media-type="application/xhtml+xml"/></manifest>
                <spine toc="ncx"><itemref idref="a"/></spine></package>""",
            "toc.ncx" to """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap>
                <navPoint id="p1"><navLabel><text>Start</text></navLabel><content src="a.html#top"/></navPoint>
                </navMap></ncx>""",
            "a.html" to "<html><body>A</body></html>",
            container = "content.opf",
        )
        EpubBook(file).use { book ->
            assertEquals(listOf(TocEntry("Start", 0, "top", 0)), book.toc)
        }
    }

    private fun epub(vararg files: Pair<String, String>, container: String = "OEBPS/content.opf"): File {
        val file = File.createTempFile("book", ".epub").apply { deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles>
                <rootfile full-path="$container" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            files.forEach { (name, text) -> put(name, text) }
        }
        return file
    }
}
