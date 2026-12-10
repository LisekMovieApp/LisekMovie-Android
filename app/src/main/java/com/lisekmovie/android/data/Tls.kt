package com.lisekmovie.android.data

import android.annotation.SuppressLint
import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

// Certificates of home servers, as in the desktop client (crates/lisek-core/src/tls.rs, LisekVerifier).
//
// Without a pin the system decides. Home servers often use a self-signed certificate the system
// does not trust; the user can then accept that exact certificate once, and the app pins its
// SHA-256 fingerprint for that server (host and port) only:
//
// - pinned and the fingerprint matches: accepted (host name and issuer are not checked, the user
//   vouched for this certificate);
// - pinned and the fingerprint differs: rejected as [CertificateIssue.Changed], even when the system
//   would trust the new one, so the user decides;
// - not pinned and the system rejects it: [CertificateIssue.Untrusted] with the fingerprint, so the
//   app can ask.
//
// The TLS handshake still checks the server's signature, so a pin cannot be met by someone who only
// copied the certificate without its private key.

/** A certificate problem the user can act on. */
sealed class CertificateIssue {
    abstract val found: String

    /** The system does not trust the certificate. */
    data class Untrusted(override val found: String) : CertificateIssue()

    /** The server shows another certificate than the one the user accepted. */
    data class Changed(val expected: String, override val found: String) : CertificateIssue()
}

class CertificateIssueException(val issue: CertificateIssue, cause: Throwable? = null) :
    CertificateException(issue.toString(), cause)

object Fingerprints {
    /** SHA-256 of a DER certificate, lowercase hex without separators. */
    fun of(der: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

    /** For people: `AB:CD:…`, so it can be compared with the server's own. */
    fun display(hex: String): String = hex.chunked(2).joinToString(":") { it.uppercase() }

    /** Key of a pin: host and port, as the TLS connection sees them. */
    fun key(host: String, port: Int): String = host.lowercase().trim('[', ']') + ":" + port

    /** A certificate issue somewhere in [error]'s causes. */
    fun issueIn(error: Throwable?): CertificateIssue? {
        var e = error
        var depth = 0
        while (e != null && depth++ < 10) {
            if (e is CertificateIssueException) return e.issue
            e = e.cause
        }
        return null
    }
}

/**
 * Checks server certificates for every client of the app, with [pinFor] giving the accepted
 * fingerprint of a `host:port`, or null.
 */
class PinningTrust(private val pinFor: (String) -> String?) {
    private val system: X509TrustManager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }
        .trustManagers.filterIsInstance<X509TrustManager>().first()

    // Every decision without a pin is the system's (and its network security config); a pin only adds
    // the one certificate the user accepted for that server.
    @SuppressLint("CustomX509TrustManager")
    private val trustManager = object : X509ExtendedTrustManager() {
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
            val ssl = socket as? SSLSocket
            val host = ssl?.handshakeSession?.peerHost ?: socket.inetAddress?.hostAddress
            check(chain, authType, host?.let { Fingerprints.key(it, socket.port) }) {
                if (system is X509ExtendedTrustManager) system.checkServerTrusted(chain, authType, socket) else system.checkServerTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
            check(chain, authType, engine.peerHost?.let { Fingerprints.key(it, engine.peerPort) }) {
                if (system is X509ExtendedTrustManager) system.checkServerTrusted(chain, authType, engine) else system.checkServerTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            check(chain, authType, null) { system.checkServerTrusted(chain, authType) }
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) = throw CertificateException("client")
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) = throw CertificateException("client")
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("client")
        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    private inline fun check(chain: Array<X509Certificate>, authType: String, key: String?, platform: () -> Unit) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("no certificate")
        val found = Fingerprints.of(leaf.encoded)
        val expected = key?.let(pinFor)
        if (expected != null) {
            if (expected == found) return
            throw CertificateIssueException(CertificateIssue.Changed(expected, found))
        }
        try {
            platform()
        } catch (e: CertificateException) {
            throw CertificateIssueException(CertificateIssue.Untrusted(found), e)
        }
    }

    /** Host names are not checked for a certificate the user accepted for this server. */
    private val hostnames = HostnameVerifier { host, session: SSLSession ->
        val pin = pinFor(Fingerprints.key(host, session.peerPort))
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
        if (pin != null && leaf != null && Fingerprints.of(leaf.encoded) == pin) true else OkHostnameVerifier.verify(host, session)
    }

    fun install(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        return builder.sslSocketFactory(context.socketFactory, trustManager).hostnameVerifier(hostnames)
    }
}
