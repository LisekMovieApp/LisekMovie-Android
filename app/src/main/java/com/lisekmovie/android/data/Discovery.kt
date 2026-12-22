package com.lisekmovie.android.data

import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import java.net.Inet6Address
import java.net.InetAddress

/**
 * An announcement of a server on the local network (`_lisek._tcp`, mDNS), before anything
 * was asked of the server. Anyone on the network can announce anything, so it is only a
 * hint: addresses outside the local network are dropped, names are cleaned, and the
 * address has to answer as the announced server (see [check]).
 */
data class Announcement(
    val serverId: String?,
    val name: String,
    /** Where the server may be reached, IPv4 first. */
    val addresses: List<HttpUrl>,
) {
    /**
     * Asks the announced addresses with [hello] (`/api/client/hello`). Null when none of them
     * is the announced LisekMovie server. A server whose certificate the system does not trust
     * is kept: choosing it shows the certificate question.
     */
    suspend fun check(hello: suspend (HttpUrl) -> ClientHello): FoundServer? {
        for (address in addresses) {
            val answer = try {
                withTimeoutOrNull(CHECK_MS) { hello(address) } ?: continue
            } catch (e: ApiException) {
                if (e.certificate == null) continue
                return FoundServer(serverId ?: Addresses.key(address), name, address)
            }
            if (answer.product != "lisek-server") continue
            if (serverId != null && answer.serverId != null && serverId != answer.serverId) continue
            val ownName = clean(answer.serverName).ifEmpty { name }
            return FoundServer(serverId ?: answer.serverId ?: Addresses.key(address), ownName, address)
        }
        return null
    }

    companion object {
        private const val NAME_CHARS = 60
        private const val MAX_ADDRESSES = 6
        private const val CHECK_MS = 6_000L

        /**
         * Reads an announcement: the instance name, the addresses and port it resolved to, and
         * its TXT record. Null when no address in it can be used.
         */
        fun read(instance: String?, ips: List<InetAddress>, port: Int, txt: Map<String, String>): Announcement? {
            if (port !in 1..65535) return null
            // Absent on servers that do not say.
            val scheme = txt["scheme"] ?: "http"
            if (scheme != "http" && scheme != "https") return null
            val addresses = ips.filter(::usable)
                .distinct()
                .sortedBy { it is Inet6Address }
                .take(MAX_ADDRESSES)
                .mapNotNull { ip ->
                    // The scope ("%wlan0") has no place in a URL.
                    val host = ip.hostAddress.orEmpty().substringBefore('%')
                    Addresses.normalize("$scheme://${if (ip is Inet6Address) "[$host]" else host}:$port")
                }
            if (addresses.isEmpty()) return null
            return Announcement(
                serverId = clean(txt["id"]).ifEmpty { null },
                name = clean(txt["name"]).ifEmpty { clean(instance) }.ifEmpty { "LisekMovie" },
                addresses = addresses,
            )
        }

        /** An address on the local network; link-local IPv6 needs the interface as well. */
        private fun usable(ip: InetAddress): Boolean {
            if (ip.isAnyLocalAddress || ip.isMulticastAddress) return false
            if (ip is Inet6Address && ip.isLinkLocalAddress) return false
            return Addresses.isLocalHost(ip.hostAddress.orEmpty().substringBefore('%'))
        }

        /** A name from the network as one line of plain text, without characters that reorder it. */
        internal fun clean(text: String?): String = text.orEmpty()
            .filterNot { it.isISOControl() || it in '\u200b'..'\u200f' || it in '\u202a'..'\u202e' || it in '\u2060'..'\u2069' }
            .take(NAME_CHARS)
            .trim()
    }
}

/** A server on the local network that answered as announced. */
data class FoundServer(
    /** The server id, or the address when the server sent no id. */
    val key: String,
    val name: String,
    val address: HttpUrl,
)

/** The list with [found] added; a server announced again replaces its older entry. */
fun List<FoundServer>.withServer(found: FoundServer): List<FoundServer> =
    (filterNot { it.key == found.key } + found).sortedWith(compareBy({ it.name.lowercase() }, { it.key }))
