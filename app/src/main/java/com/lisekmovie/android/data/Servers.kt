package com.lisekmovie.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

/**
 * A saved server. Its identity is the normalized address ("API 0 / legacy"
 * compatibility mode, as in the desktop client); [serverId] is kept for the
 * future public server-info endpoint (proposals/SERVER_TODO.md in the desktop repo).
 */
@Serializable
data class ServerEntry(
    val id: String,
    val name: String,
    val url: String,
    val version: String? = null,
    val serverId: String? = null,
    val username: String? = null,
    val lastUsedAt: Long = 0,
    /** SHA-256 of the certificate the user accepted for this server (self-signed HTTPS), or null. */
    @SerialName("cert_sha256") val certSha256: String? = null,
) {
    val baseUrl: HttpUrl? get() = url.toHttpUrlOrNull()
}

/** A signed-in session on one server. */
data class Session(
    val server: ServerEntry,
    val baseUrl: HttpUrl,
    val token: String,
    val username: String,
)

object Addresses {
    /**
     * Normalizes what the user typed: adds `http://` when there is no scheme,
     * drops a trailing slash, keeps a port and a base path (`/lisek`).
     * Null when it is not a valid http(s) URL.
     */
    fun normalize(input: String): HttpUrl? {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        return url.newBuilder().query(null).fragment(null).build()
    }

    /** LisekMovie server's default port. */
    const val DEFAULT_PORT = 8096

    /**
     * Addresses to try, in order, for what the user typed. A port the user typed is
     * used exactly. Without a port: plain http tries the default port 8096 first, then
     * the scheme's own port (80); https tries 443 first (reverse proxy), then 8096.
     */
    fun candidates(input: String): List<HttpUrl> {
        val url = normalize(input) ?: return emptyList()
        if (hasExplicitPort(input)) return listOf(url)
        val alt = url.newBuilder().port(DEFAULT_PORT).build()
        return if (url.isHttps) listOf(url, alt) else listOf(alt, url)
    }

    /** True when the typed address names a port, e.g. `10.0.0.5:80` or `[fd00::1]:8096`. */
    fun hasExplicitPort(input: String): Boolean {
        val trimmed = input.trim()
        val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@').let { if (']' in it) it.substringAfterLast(']') else it }
        return Regex(":\\d+$").containsMatchIn(hostPort)
    }

    /** The stored form of an address: no trailing slash. */
    fun key(url: HttpUrl): String = url.toString().trimEnd('/')

    /**
     * Plain `http://` is allowed only for addresses on a local or private
     * network (LAN, VPN such as WireGuard or Tailscale, `.local` names).
     * Public addresses must use HTTPS. See docs/ADR-002-network-security.md.
     */
    fun cleartextAllowed(url: HttpUrl): Boolean = url.isHttps || isLocalHost(url.host)

    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || !h.contains('.') && !h.contains(':')) return true // single-label LAN name
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".internal")) return true
        val literal = isIpLiteral(h)
        if (!literal) return false
        val bytes = runCatching { InetAddress.getByName(h).address }.getOrNull() ?: return false
        return if (bytes.size == 4) {
            val a = bytes[0].toInt() and 0xff
            val b = bytes[1].toInt() and 0xff
            a == 10 || a == 127 ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 169 && b == 254) ||
                (a == 100 && b in 64..127) // CGNAT range, used by Tailscale
        } else {
            val first = bytes[0].toInt() and 0xff
            val second = bytes[1].toInt() and 0xff
            (first and 0xfe) == 0xfc || // fc00::/7 unique local
                (first == 0xfe && (second and 0xc0) == 0x80) || // fe80::/10 link local
                bytes.dropLast(1).all { it.toInt() == 0 } && bytes.last().toInt() == 1 // ::1
        }
    }

    // Only literals are checked: a name is never resolved here (no DNS lookups on the UI thread).
    private fun isIpLiteral(h: String): Boolean =
        h.contains(':') || h.all { it.isDigit() || it == '.' } && h.count { it == '.' } == 3
}
