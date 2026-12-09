package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BooksTest {
    private fun detail() = AudiobookDetail(
        book = Audiobook(durationSeconds = 300.0),
        files = listOf(
            AudiobookFile(id = "a", offsetSeconds = 0.0, durationSeconds = 100.0, native = true),
            AudiobookFile(id = "b", offsetSeconds = 100.0, durationSeconds = 200.0, native = false),
        ),
        chapters = listOf(BookChapter("1", 0.0), BookChapter("2", 150.0)),
    )

    @Test
    fun locateMapsBookTimeToFiles() {
        val d = detail()
        assertEquals(0 to 0.0, d.locate(0.0))
        assertEquals(0 to 99.0, d.locate(99.0))
        assertEquals(1 to 0.0, d.locate(100.0))
        assertEquals(1 to 150.0, d.locate(250.0))
        assertEquals(1 to 200.0, d.locate(999.0))
        assertNull(AudiobookDetail().locate(5.0))
        assertEquals(0, d.chapterAt(149.0))
        assertEquals(1, d.chapterAt(151.0))
    }

    @Test
    fun streamPathSendsStartOnlyForConvertedFiles() {
        val d = detail()
        assertEquals("/api/audiobooks/files/a/stream", d.files[0].streamPath(30.0))
        assertEquals("/api/audiobooks/files/b/stream?start=30.0", d.files[1].streamPath(30.0))
        assertEquals("/api/audiobooks/files/b/stream", d.files[1].streamPath(0.2))
    }

    @Test
    fun resumeRestartsFinishedBooks() {
        val d = detail()
        assertEquals(120.0, d.copy(book = d.book.copy(positionSeconds = 120.0)).resumeAt(), 0.0)
        assertEquals(0.0, d.copy(book = d.book.copy(positionSeconds = 120.0, finished = true)).resumeAt(), 0.0)
        assertEquals(0.0, d.copy(book = d.book.copy(positionSeconds = 298.0)).resumeAt(), 0.0)
    }

    @Test
    fun progressJsonLeavesOutNulls() {
        val json = ApiClient.json
        assertEquals("""{"position_seconds":12.5,"speed":3.0}""", json.encodeToString(AudiobookProgress.serializer(), AudiobookProgress.at(12.5, 9f)))
        assertEquals("""{"position_seconds":0.0,"finished":false}""", json.encodeToString(AudiobookProgress.serializer(), AudiobookProgress.mark(false, 50.0)))
    }

    @Test
    fun speedsAndLabels() {
        assertEquals("1×", speedLabel(1f))
        assertEquals("1.25×", speedLabel(1.25f))
        assertEquals("1.5×", speedLabel(1.5f))
        assertTrue(BOOK_SPEEDS.all { it in SPEED_MIN..SPEED_MAX })
        assertTrue(BOOK_SPEEDS.first() == 0.75f && BOOK_SPEEDS.last() == 2.5f)
    }

    @Test
    fun decodesServerBook() {
        val book = ApiClient.json.decodeFromString(
            AudiobookDetail.serializer(),
            """{"book":{"id":"ab-1","title":"T","duration_seconds":80.0,"position_seconds":null,"speed":null,"locked_fields":[]},
               "files":[{"id":"f","offset_seconds":0.0,"duration_seconds":40.0,"native":false}],"chapters":[],"bookmarks":[]}""",
        )
        assertEquals(80.0, book.duration, 0.0)
        assertEquals(false, book.files[0].native)
        assertEquals(0f, book.book.fraction, 0f)
    }
}
