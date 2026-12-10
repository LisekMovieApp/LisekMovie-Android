package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import javax.net.ssl.SSLHandshakeException

class TlsTest {
    @Test
    fun fingerprintsMatchDesktop() {
        // Same value as crates/lisek-core/src/tls.rs fingerprint_formats.
        val fp = Fingerprints.of("abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", fp)
        assertEquals("BA:78:16:BF", Fingerprints.display(fp).take(11))
    }

    @Test
    fun pinKeys() {
        assertEquals("nas.local:8443", Fingerprints.key("NAS.local", 8443))
        assertEquals("fd00::1:443", Fingerprints.key("[fd00::1]", 443))
    }

    @Test
    fun findsIssueInCauses() {
        val issue = CertificateIssue.Changed("aa", "bb")
        val wrapped = IOException("io", SSLHandshakeException("handshake").apply { initCause(CertificateIssueException(issue)) })
        assertEquals(issue, Fingerprints.issueIn(wrapped))
        val api = ApiException.unreachable(wrapped)
        assertEquals("certificate", api.code)
        assertEquals(issue, api.certificate)
        assertNull(Fingerprints.issueIn(IOException("refused")))
        assertEquals("connect", ApiException.unreachable(IOException("refused")).code)
    }
}
