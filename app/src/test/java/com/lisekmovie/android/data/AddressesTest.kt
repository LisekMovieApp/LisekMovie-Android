package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressesTest {
    private fun tried(input: String) = Addresses.candidates(input).map { it.toString().trimEnd('/') }

    @Test
    fun noPortTriesDefaultPortFirstForHttp() {
        assertEquals(listOf("http://192.168.1.20:8096", "http://192.168.1.20"), tried("192.168.1.20"))
        assertEquals(listOf("http://nas.local:8096/lisek", "http://nas.local/lisek"), tried("http://nas.local/lisek/"))
    }

    @Test
    fun noPortTriesSchemePortFirstForHttps() {
        assertEquals(listOf("https://movies.example.com", "https://movies.example.com:8096"), tried("https://movies.example.com"))
    }

    @Test
    fun typedPortIsUsedExactly() {
        assertEquals(listOf("http://192.168.1.20:8096"), tried("192.168.1.20:8096"))
        assertEquals(listOf("http://192.168.1.20"), tried("192.168.1.20:80"))
        assertEquals(listOf("https://movies.example.com:8443"), tried("https://movies.example.com:8443"))
        assertEquals(listOf("http://[fd00::1]:9000"), tried("[fd00::1]:9000"))
    }

    @Test
    fun explicitPortDetection() {
        assertTrue(Addresses.hasExplicitPort("http://user@host:1234/x"))
        assertFalse(Addresses.hasExplicitPort("[fd00::1]"))
        assertFalse(Addresses.hasExplicitPort("host/path:8096"))
        assertTrue(Addresses.candidates("").isEmpty())
    }

    @Test
    fun plainHttpOnlyInPrivateNetworks() {
        val allowed = listOf(
            "192.168.1.20", "10.0.0.5", "172.16.0.1", "172.31.255.254", "169.254.1.1", "127.0.0.1",
            "100.64.0.1", "100.127.255.254", "[fd00::1]", "[fe80::1]", "[::1]",
            "localhost", "nas", "nas.local", "nas.lan", "nas.home.arpa", "NAS.LOCAL",
        )
        for (host in allowed) assertTrue(host, Addresses.cleartextAllowed(Addresses.normalize("http://$host:8096")!!))
        val refused = listOf(
            "8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.1.1", "100.63.0.1", "100.128.0.1", "11.0.0.1",
            "[2001:db8::1]", "movies.example.com", "nas.local.example.com", "10.0.0.5.example.com",
        )
        for (host in refused) {
            assertFalse(host, Addresses.cleartextAllowed(Addresses.normalize("http://$host:8096")!!))
            assertTrue(host, Addresses.cleartextAllowed(Addresses.normalize("https://$host")!!))
        }
    }
}
