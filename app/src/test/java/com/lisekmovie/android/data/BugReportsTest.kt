package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportsTest {
    @Test
    fun secretsAreRemoved() {
        val log = """
            GET /api/x?ticket=abc123&w=500 Authorization: Bearer eyJhbGciOi.x.y
            {"token":"t0k3n","token_type":"bearer","user":"ola"}
            password=hunter2 api_key: k-1, cookie=sid1; session_token=s3cr3t
            Authorization: LisekMovie Client="LisekMovie Android", Version="0.4.1", Token="tt99"
        """.trimIndent()
        val clean = BugReports.redact(log)
        for (secret in listOf("abc123", "eyJhbGciOi", "t0k3n", "hunter2", "k-1", "sid1", "s3cr3t", "tt99")) {
            assertFalse("$secret left in: $clean", clean.contains(secret))
        }
        assertTrue(clean.contains("w=500"))
        assertTrue(clean.contains("\"user\":\"ola\""))
        assertTrue(clean.contains("token_type"))
    }

    @Test
    fun ordinaryWordsStay() {
        val line = "player: tokenizer ready, passwordless mode off, 3 tickets"
        assertEquals(line, BugReports.redact(line))
    }

    @Test
    fun longLogsKeepWholeLinesFromTheEnd() {
        val log = List(5000) { "x".repeat(99) }.joinToString("\n")
        val clean = BugReports.redact(log)
        assertTrue(clean.length <= BugReports.MAX_LOG_BYTES)
        assertTrue(clean.lines().all { it.length == 99 })
    }

    @Test
    fun pictureTypesComeFromTheSignature() {
        assertEquals("image/png", BugReports.imageType(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0)))
        assertEquals("image/jpeg", BugReports.imageType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals(null, BugReports.imageType("GIF89a".toByteArray()))
    }
}
