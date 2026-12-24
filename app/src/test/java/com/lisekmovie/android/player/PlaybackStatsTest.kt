package com.lisekmovie.android.player

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStatsTest {
    private val polish = Locale.forLanguageTag("pl")

    @Test
    fun `a slow start after another track is not a stall`() {
        val stalls = StallTracker(windowMs = 120_000, settleMs = 4_000)
        stalls.expectBuffering(10_000)
        stalls.buffering(11_000)
        assertNull(stalls.since)
        // Longer than expected: timed, so a dead stream is noticed, but not counted.
        stalls.buffering(15_000)
        assertNotNull(stalls.since)
        assertEquals(0, stalls.recent(15_000))
        // Nor a reason for a lower quality, however long it takes.
        assertEquals(0L, stalls.lasting(30_000))
        stalls.ready()
        assertNull(stalls.since)
    }

    @Test
    fun `buffering in the middle is a stall until the window passes`() {
        val stalls = StallTracker(windowMs = 120_000, settleMs = 4_000)
        stalls.expectBuffering(0)
        stalls.ready()
        stalls.buffering(20_000)
        stalls.buffering(21_000)
        assertEquals(1, stalls.recent(22_000))
        assertEquals(9_000L, stalls.lasting(29_000))
        stalls.ready()
        stalls.buffering(40_000)
        assertEquals(2, stalls.recent(41_000))
        assertEquals(1, stalls.recent(141_000))
        stalls.clear()
        assertEquals(0, stalls.recent(141_000))
    }

    @Test
    fun `titles that only name the language again`() {
        for (title in listOf("Polish", "pol", "pol - polski", "Polski", "PL")) assertTrue(title, repeatsLanguage(title, "pol", polish))
        assertTrue(repeatsLanguage("English", "en", polish))
        assertTrue(repeatsLanguage("angielski", "eng", polish))
        for (title in listOf("Lektor", "Polish SDH", "English", "5.1")) assertFalse(title, repeatsLanguage(title, "pol", polish))
        assertFalse(repeatsLanguage("Commentary", null, polish))
    }

    @Test
    fun `codec names of the source line`() {
        assertEquals("1080p · H.264 · SDR", spelledCodecs("1080p · H264 · SDR"))
        assertEquals("4K · HEVC · HDR10", spelledCodecs("4K · HEVC · HDR10"))
    }

    @Test
    fun `average bitrate from the size of the file`() {
        assertEquals(9_000_000L, totalFromRange("bytes 0-99/9000000"))
        assertNull(totalFromRange("bytes 0-99/*"))
        assertNull(totalFromRange(null))
        assertEquals(1_200_000L, averageBitrate(9_000_000, 60.0))
        assertNull(averageBitrate(9_000_000, null))
    }

    @Test
    fun `the buffer line stays inside the chart`() {
        assertEquals(30f, bufferTop(listOf(3f, 12f)), 0f)
        assertEquals(66f, bufferTop(listOf(10f, 60f)), 0.01f)
    }

    @Test
    fun `subtitles rise only over a picture the bar covers`() {
        assertEquals(0.25f, liftFraction(100f, 400f), 0.001f)
        assertEquals(0f, liftFraction(-50f, 400f), 0f)
        assertEquals(0f, liftFraction(50f, 0f), 0f)
    }

    @Test
    fun `where subtitles with their own place end`() {
        assertNull(placedMargin(-Float.MAX_VALUE, fraction = false, anchoredAtEnd = false))
        // WebVTT without a position: the last line, and the one above it.
        assertEquals(0f, placedMargin(-1f, fraction = false, anchoredAtEnd = false)!!, 0f)
        assertEquals(0f, placedMargin(-2f, fraction = false, anchoredAtEnd = false)!!, 0f)
        assertEquals(0.08f, placedMargin(0.92f, fraction = true, anchoredAtEnd = true)!!, 0.001f)
        // At the top of the picture they stay where they are.
        assertNull(placedMargin(0.05f, fraction = true, anchoredAtEnd = false))
        assertNull(placedMargin(0f, fraction = false, anchoredAtEnd = false))
    }
}
