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
}
