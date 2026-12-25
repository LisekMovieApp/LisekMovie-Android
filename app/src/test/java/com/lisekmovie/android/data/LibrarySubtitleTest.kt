package com.lisekmovie.android.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibrarySubtitleTest {
    private fun library(fields: String) = Json.decodeFromString<Library>("""{"id":"a","name":"Seriale"$fields}""")

    @Test fun showsTheSubtitleOnThePageAndInTheBar() {
        val library = library(""","subtitle":" TV ","subtitle_in_nav":true""")
        assertEquals("TV", library.subtitleText)
        assertEquals("TV", library.navSubtitle)
    }

    @Test fun keepsItOffTheBarWhenTheAdministratorSaysSo() {
        val library = library(""","subtitle":"TV","subtitle_in_nav":false""")
        assertEquals("TV", library.subtitleText)
        assertNull(library.navSubtitle)
    }

    @Test fun showsNothingWithoutASubtitle() {
        for (fields in listOf("", ""","subtitle":null""", ""","subtitle":"  """")) assertNull(library(fields).navSubtitle)
    }
}
