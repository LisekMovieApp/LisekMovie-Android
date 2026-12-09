package com.lisekmovie.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

class ReleasesTest {
    private fun v(s: String) = Version.parse(s)!!

    @Test
    fun parsesAndOrdersVersions() {
        assertEquals("0.1.0-m4", v("v0.1.0-m4").toString())
        assertTrue(v("0.1.0-m10") > v("0.1.0-m9"))
        assertTrue(v("0.1.0") > v("0.1.0-m9"))
        assertTrue(v("0.1.0-m4") > v("0.1.0-dev"))
        assertTrue(v("0.2.0-m1") > v("0.1.0"))
        assertTrue(v("0.1.0-m4.1") > v("0.1.0-m4"))
        assertTrue(v("0.10.0") > v("0.9.0"))
        assertEquals(v("0.1.0"), v("0.1.0+build.5"))
        assertNull(Version.parse("latest"))
        assertNull(Version.parse("1.2"))
        assertNull(Version.parse("1.2.3-"))
    }

    private fun release(tag: String, prerelease: Boolean = false, draft: Boolean = false) =
        GithubRelease(tagName = tag, htmlUrl = "https://example.invalid/$tag", prerelease = prerelease, draft = draft)

    @Test
    fun picksTheNewestNewerRelease() {
        val list = listOf(
            release("v0.3.0", draft = true),
            release("v0.2.1-beta1", prerelease = true),
            release("v0.2.0"),
            release("v0.1.0"),
            release("not-a-version"),
        )
        assertEquals("v0.2.0", pickNewer(list, "0.1.0", false)!!.tag)
        assertNull(pickNewer(list, "0.2.0", false))
        // Pre-releases only when asked, or when this build is a pre-release.
        assertEquals("v0.2.1-beta1", pickNewer(list, "0.2.0", true)!!.tag)
        assertEquals("v0.2.1-beta1", pickNewer(list, "0.2.1-alpha", false)!!.tag)
        // Drafts never.
        assertNull(pickNewer(list, "0.2.1", true))
    }

    @Test
    fun parsesGithubJson() {
        val body = """
            [{"tag_name":"v0.2.0","name":"","html_url":"https://github.com/x/releases/tag/v0.2.0",
              "prerelease":false,"draft":false,"extra":1,
              "assets":[{"name":"LisekMovie-0.2.0.apk","browser_download_url":"https://github.com/x/a.apk","size":42},
                        {"name":"SHA256SUMS","browser_download_url":"https://github.com/x/SHA256SUMS","size":90}]}]
        """.trimIndent()
        val newer = pickNewer(parseReleases(body), "0.1.0", false)!!
        assertEquals("0.2.0", newer.version)
        assertEquals("v0.2.0", newer.name)
        assertEquals(42L, newer.asset(apkName("0.2.0"))!!.size)
        assertEquals("https://github.com/x/SHA256SUMS", newer.asset(CHECKSUMS)!!.url)
    }

    @Test
    fun parsesChecksums() {
        val a = "a".repeat(64)
        val text = "$a  LisekMovie-0.2.0.apk\n${"B".repeat(64)} *other.apk\nbad line\n"
        val sums = parseChecksums(text)
        assertEquals(a, sums["LisekMovie-0.2.0.apk"])
        assertEquals("b".repeat(64), sums["other.apk"])
        assertEquals(2, sums.size)
    }

    @Test
    fun onlyHttps() {
        assertTrue(allowedUrl("https://github.com/x"))
        assertFalse(allowedUrl("http://github.com/x"))
        assertFalse(allowedUrl("file:///sdcard/x.apk"))
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun keepsAFileThatMatchesItsChecksum() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val dest = File.createTempFile("update", ".apk")
        var last = 0L
        copyVerified(ByteArrayInputStream(data), dest, sha256(data).uppercase()) { last = it }
        assertEquals(data.size.toLong(), dest.length())
        assertEquals(data.size.toLong(), last)
        dest.delete()
    }

    @Test
    fun deletesAFileWithTheWrongChecksum() {
        val dest = File.createTempFile("update", ".apk")
        try {
            copyVerified(ByteArrayInputStream(byteArrayOf(1, 2, 3)), dest, "0".repeat(64))
            fail("a wrong checksum must fail")
        } catch (e: UpdateException) {
            assertTrue(e.message!!.contains("checksum mismatch"))
        }
        assertFalse(dest.exists())
    }

    @Test
    fun deletesAFileOverTheSizeLimit() {
        val dest = File.createTempFile("update", ".apk")
        try {
            copyVerified(ByteArrayInputStream(ByteArray(1000)), dest, null, limit = 100)
            fail("a too large file must fail")
        } catch (e: UpdateException) {
            assertTrue(e.message!!.contains("too large"))
        }
        assertFalse(dest.exists())
    }
}
