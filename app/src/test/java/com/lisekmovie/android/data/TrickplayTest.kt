package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrickplayTest {
    private val manifest = TrickplayManifest(
        intervalSeconds = 10,
        width = 320,
        height = 180,
        columns = 5,
        rows = 4,
        count = 45,
        sheets = listOf("/s/0", "/s/1", "/s/2"),
    )

    @Test
    fun firstTile() {
        assertEquals(TrickplayManifest.Tile(0, 0, 0, 320, 180), manifest.tileAt(0.0))
    }

    @Test
    fun tileInsideSheet() {
        // Thumbnail 7: column 2, row 1 of the first sheet.
        assertEquals(TrickplayManifest.Tile(0, 640, 180, 320, 180), manifest.tileAt(75.0))
    }

    @Test
    fun nextSheet() {
        // Thumbnail 21: second sheet, cell 1.
        assertEquals(TrickplayManifest.Tile(1, 320, 0, 320, 180), manifest.tileAt(215.0))
    }

    @Test
    fun pastTheEndUsesLastThumbnail() {
        // Thumbnail 44: third sheet, cell 4.
        assertEquals(TrickplayManifest.Tile(2, 1280, 0, 320, 180), manifest.tileAt(10_000.0))
    }

    @Test
    fun invalidInput() {
        assertNull(manifest.tileAt(-1.0))
        assertNull(manifest.tileAt(Double.NaN))
        assertNull(TrickplayManifest().tileAt(5.0))
        assertNull(manifest.copy(sheets = listOf("/s/0")).tileAt(215.0))
    }
}
