package com.lisekmovie.android.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkNamesTest {
    private val item = "0b0c7a3e-3f2b-4a55-9a43-1c1f4a2d9b10-wide"

    @Test
    fun namesAreStableAndDoNotTellTheItem() {
        val name = ArtworkNames.of(ByteArray(32) { 1 }, item)
        assertEquals(name, ArtworkNames.of(ByteArray(32) { 1 }, item))
        assertTrue(ArtworkNames.isName(name))
        assertNotEquals(name, ArtworkNames.of(ByteArray(32) { 2 }, item))
        assertNotEquals(name, ArtworkNames.of(ByteArray(32) { 1 }, item.replace("wide", "poster")))
    }

    @Test
    fun oldNamesAndPathsAreNotNames() {
        for (name in listOf(item, "", "..", "../servers", "a".repeat(63), "A".repeat(64))) assertFalse(name, ArtworkNames.isName(name))
    }
}
