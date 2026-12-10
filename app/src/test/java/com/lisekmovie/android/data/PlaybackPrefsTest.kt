package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPrefsTest {
    private val tracks = listOf(
        AudioTrack(index = 1, language = "eng", isDefault = true),
        AudioTrack(index = 2, language = "pol"),
        AudioTrack(index = 3, language = "ger"),
    )

    @Test
    fun languageListIsCleaned() {
        assertEquals(listOf("pol", "eng", "de"), PlaybackPrefs.languageList(" pol, ENG;de ,,x1"))
        assertTrue(PlaybackPrefs.languageList("").isEmpty())
    }

    @Test
    fun sameLanguageAcrossCodeForms() {
        assertTrue(PlaybackPrefs.sameLanguage("pol", "pl"))
        assertTrue(PlaybackPrefs.sameLanguage("pl-PL", "pol"))
        assertTrue(PlaybackPrefs.sameLanguage("ger", "deu"))
        assertTrue(!PlaybackPrefs.sameLanguage("eng", "pol"))
    }

    @Test
    fun picksFirstPreferredAudio() {
        assertEquals(2, PlaybackPrefs(audioLanguages = "pol,eng").pickAudio(tracks, selected = 1))
        // The server's choice already speaks the first language: keep it.
        assertNull(PlaybackPrefs(audioLanguages = "eng,pol").pickAudio(tracks, selected = 1))
        assertEquals(3, PlaybackPrefs(audioLanguages = "de").pickAudio(tracks, selected = null))
        // Nothing preferred in the file, or no list: the server decides.
        assertNull(PlaybackPrefs(audioLanguages = "fra").pickAudio(tracks, selected = 1))
        assertNull(PlaybackPrefs(audioLanguages = "").pickAudio(tracks, selected = 1))
        assertNull(PlaybackPrefs(audioLanguages = "pol").pickAudio(tracks.take(1), selected = 1))
    }

    @Test
    fun passwordBodyLeavesOutMissingCurrent() {
        assertEquals(
            """{"new_password":"abcdefgh"}""",
            ApiClient.json.encodeToString(PasswordRequest.serializer(), PasswordRequest(null, "abcdefgh")),
        )
        assertEquals(
            """{"ui_language":"en"}""",
            ApiClient.json.encodeToString(LanguageRequest.serializer(), LanguageRequest("en")),
        )
    }
}
