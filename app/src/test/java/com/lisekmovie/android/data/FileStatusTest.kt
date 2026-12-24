package com.lisekmovie.android.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileStatusTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun missingWinsAndSeriesCardsAreMarked() {
        val marks = FileMarks(
            json.decodeFromString(
                """{"reuploaded":[
                    {"id":"e1","series_item_id":"s1","reuploaded_at":"2026-12-21T09:00:00Z","missing":false},
                    {"id":"m1","series_item_id":null,"reuploaded_at":"2026-12-21T09:00:00Z","missing":true}],
                    "missing":["m1","m2"],"later":1}""",
            ),
        )
        assertEquals(FileMark.Reuploaded, marks.of("e1"))
        assertEquals(FileMark.Reuploaded, marks.of("s1"))
        assertEquals(FileMark.Missing, marks.of("m1"))
        assertEquals(FileMark.Missing, marks.of("m2"))
        assertNull(marks.of("x"))
        assertNull(marks.of(null))
    }

    @Test
    fun onlyKnownFactsThatDifferAreListed() {
        val status = json.decodeFromString<FileStatus>(
            """{"state":null,"missing_since":null,"reuploaded_at":"2026-12-21T09:00:00Z","reupload_change":{
                "before":{"height":720,"size":100,"video_codec":"h264","duration":5400.2},
                "after":{"height":1080,"size":null,"video_codec":"H264","duration":5400.9}}}""",
        )
        assertFalse(status.isMissing)
        assertEquals(listOf(FileDifference.Height(720, 1080)), status.change!!.differences)
        assertEquals(emptyList<FileDifference>(), ReuploadChange().differences)
    }

    @Test
    fun missingFile() {
        assertTrue(json.decodeFromString<FileStatus>("""{"state":"missing","missing_since":"2026-12-21T09:00:00Z"}""").isMissing)
        assertFalse(json.decodeFromString<FileStatus>("{}").isMissing)
    }
}
