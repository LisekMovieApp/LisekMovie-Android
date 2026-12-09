package com.lisekmovie.android.data

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTest {
    @Test
    fun lrcLinesSortedAndMultiStamp() {
        val lyrics = Lyrics(kind = "lrc", text = "[ar:Someone]\n[00:12.50]second\n[00:01.00][00:30.00]first\n")
        assertEquals(listOf(1.0 to "first", 12.5 to "second", 30.0 to "first"), lyrics.lines())
    }

    @Test
    fun plainLyricsOneLinePerTextLine() {
        assertEquals(listOf(0.0 to "a", 0.0 to "b"), Lyrics(kind = "plain", text = "a\nb").lines())
    }

    @Test
    fun streamPathStartOnlyForConvertedStreams() {
        val native = Track(id = "t1")
        assertEquals("/api/music/tracks/t1/stream", native.streamPath(20.0))
        val converted = Track(id = "t1", native = false)
        assertEquals("/api/music/tracks/t1/stream?start=20.0", converted.streamPath(20.0))
        assertEquals("/api/music/tracks/t1/stream", converted.streamPath(0.0))
    }

    @Test
    fun durations() {
        assertEquals("3:25", formatDuration(205.0))
        assertEquals("1:02:03", formatDuration(3723.0))
        assertEquals("0:00", formatDuration(null))
    }

    @Test
    fun trackDecodesWithDefaults() {
        val t = ApiClient.json.decodeFromString<Track>("""{"id":"x","title":"Song","has_cover":true,"album_id":"a1","unknown":1}""")
        assertTrue(t.native)
        assertFalse(t.liked)
        assertEquals("/api/music/albums/a1/cover", t.coverPath)
    }

    @Test
    fun heartbeatBody() {
        val body = ApiClient.json.encodeToString(Heartbeat("music", "t1", 12.0, null, playing = true, ended = false))
        assertEquals("""{"kind":"music","subject_id":"t1","position_seconds":12.0,"playing":true,"ended":false}""", body)
    }
}
