package com.lisekmovie.android.data

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class DiscoveryTest {
    private fun ips(vararg list: String) = list.map { InetAddress.getByName(it) }

    private fun announced(id: String? = "abc", vararg addresses: String = arrayOf("192.168.1.20")) =
        Announcement.read("Salon", ips(*addresses), 8096, listOfNotNull(id?.let { "id" to it }).toMap())!!

    @Test
    fun fullRecord() {
        val found = Announcement.read(
            "Salon",
            ips("fd00::5", "192.168.1.20", "fe80::1"),
            8096,
            mapOf("id" to "abc", "name" to "Dom", "version" to "1.2.0", "api" to "1", "path" to "/api", "scheme" to "http"),
        )!!
        assertEquals("abc", found.serverId)
        assertEquals("Dom", found.name)
        assertEquals(
            listOf("http://192.168.1.20:8096", "http://[fd00::5]:8096"),
            found.addresses.map(Addresses::key),
        )
    }

    @Test
    fun bareAndHttpsRecords() {
        val bare = announced(id = null)
        assertEquals("Salon", bare.name)
        assertNull(bare.serverId)
        val https = Announcement.read(null, ips("192.168.1.20"), 443, mapOf("scheme" to "https"))!!
        assertEquals("LisekMovie", https.name)
        assertTrue(https.addresses.single().isHttps)
    }

    @Test
    fun unusableRecords() {
        assertNull("public address", Announcement.read("x", ips("8.8.8.8"), 8096, emptyMap()))
        assertNull("no port", Announcement.read("x", ips("192.168.1.20"), 0, emptyMap()))
        assertNull("scheme", Announcement.read("x", ips("192.168.1.20"), 80, mapOf("scheme" to "file")))
        assertNull("link-local", Announcement.read("x", ips("fe80::1"), 80, emptyMap()))
        assertNull("nothing resolved", Announcement.read("x", emptyList(), 80, emptyMap()))
    }

    @Test
    fun namesAreOnePlainLine() {
        assertEquals("Dom<b>x</b>", PlainText.line(" Dom\n\u202e<b>x</b>\u0007 ", 60))
        assertEquals(60, PlainText.line("ą".repeat(500), 60).length)
    }

    @Test
    fun theServerMustAnswerAsAnnounced() = runBlocking {
        val lisek: suspend (HttpUrl) -> ClientHello = { ClientHello(product = "lisek-server", serverId = "abc", serverName = "Dom") }
        val found = announced().check(lisek)!!
        assertEquals("Dom", found.name)
        assertEquals("abc", found.key)
        assertNull("another server", announced(id = "other").check(lisek))
        assertNull("another product", announced().check { ClientHello(product = "something") })
        assertNull("no answer", announced().check { throw ApiException(0, "network") })
        // The first address does not answer, the second one does.
        val second = announced("abc", "10.0.0.1", "192.168.1.20").check {
            if (it.host == "10.0.0.1") throw ApiException(0, "network") else lisek(it)
        }
        assertEquals("192.168.1.20", second!!.address.host)
    }

    @Test
    fun oneEntryPerServer() {
        val (a, b) = announced().addresses.single() to announced("abc", "10.0.0.7").addresses.single()
        val list = emptyList<FoundServer>()
            .withServer(FoundServer("1", "Salon", a))
            .withServer(FoundServer("2", "dom", a))
            .withServer(FoundServer("1", "Salon", b))
        assertEquals(listOf("2", "1"), list.map { it.key })
        assertEquals(b, list.last().address)
    }
}
