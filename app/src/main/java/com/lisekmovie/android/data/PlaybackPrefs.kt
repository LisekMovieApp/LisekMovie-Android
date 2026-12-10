package com.lisekmovie.android.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** When subtitles turn on by themselves (desktop's `SubtitleMode`). */
enum class SubtitleMode(val id: String) {
    /** The server's default track, as the file marks it. */
    Auto("auto"),

    /** A track in a preferred language whenever there is one. */
    Always("always"),

    /** Only forced tracks (signs and foreign dialogue). */
    ForcedOnly("forced"),

    /** None until picked in the player. */
    Off("off"),
}

/** Subtitle text size of the web player (`small`, `medium`, `large`). */
enum class SubtitleSize(val id: String, val scale: Float) {
    Small("small", 0.78f),
    Medium("medium", 1f),
    Large("large", 1.26f),
}

/**
 * Video player choices kept on this device, as the desktop client keeps them in
 * settings.json and the web player per browser: preferred audio and subtitle
 * languages, when subtitles turn on, their size and background, and autoplay of
 * the next episode. Quality lives in [com.lisekmovie.android.player.Quality].
 */
data class PlaybackPrefs(
    val audioLanguages: String = DEFAULT_LANGUAGES,
    val subtitleLanguages: String = DEFAULT_LANGUAGES,
    val subtitleMode: SubtitleMode = SubtitleMode.Auto,
    val subtitleSize: SubtitleSize = SubtitleSize.Medium,
    /** Opacity of the box behind subtitles, in percent (one of [BACKGROUNDS]). */
    val subtitleBackground: Int = 25,
    /** Start the next episode after the 10 s countdown. */
    val autoplayNext: Boolean = true,
) {
    /**
     * The audio stream to ask for: the first preferred language the file has, unless
     * the server's choice already speaks one of them at least as preferred.
     * Null keeps the server's choice.
     */
    fun pickAudio(tracks: List<AudioTrack>, selected: Int?): Int? {
        val wanted = languageList(audioLanguages)
        if (wanted.isEmpty() || tracks.size < 2) return null
        fun rank(track: AudioTrack): Int = track.language?.let { lang ->
            wanted.indexOfFirst { sameLanguage(it, lang) }
        }?.takeIf { it >= 0 } ?: Int.MAX_VALUE
        val best = tracks.filter { rank(it) != Int.MAX_VALUE }
            .minWithOrNull(compareBy<AudioTrack> { rank(it) }.thenByDescending { it.isDefault })
            ?: return null
        val current = tracks.firstOrNull { it.index == selected } ?: tracks.firstOrNull { it.isDefault }
        if (current != null && rank(current) <= rank(best)) return null
        return best.index
    }

    companion object {
        const val DEFAULT_LANGUAGES = "pol,eng"
        val BACKGROUNDS = listOf(0, 25, 50, 75, 100)

        /** "pol, ENG;de" → [pol, eng, de]: lower case, letters and dashes only. */
        fun languageList(value: String): List<String> =
            value.split(',', ' ', ';')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c == '-' } }

        /** "pol", "pl" and "pl-PL" are the same language. */
        fun sameLanguage(a: String, b: String): Boolean = normalize(a) == normalize(b)

        private fun normalize(code: String): String {
            val base = code.lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
            if (base.length != 3) return base
            // ISO 639-2 (pol, eng, ger/deu) to 639-1 where Java knows it.
            return Locale.getAvailableLocales().firstOrNull {
                runCatching { it.isO3Language }.getOrNull() == base
            }?.language ?: BIBLIOGRAPHIC[base] ?: base
        }

        /** 639-2/B codes Java does not map (it knows only the /T ones). */
        private val BIBLIOGRAPHIC = mapOf(
            "ger" to "de", "fre" to "fr", "dut" to "nl", "cze" to "cs", "slo" to "sk",
            "chi" to "zh", "gre" to "el", "per" to "fa", "rum" to "ro", "wel" to "cy",
            "arm" to "hy", "baq" to "eu", "geo" to "ka", "ice" to "is", "mac" to "mk",
            "may" to "ms", "bur" to "my", "alb" to "sq", "tib" to "bo",
        )
    }
}

/** Stores [PlaybackPrefs]; every change is saved at once. */
class PlaybackStore(context: Context) {
    private val prefs = context.getSharedPreferences("lisek_player", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())

    val value: StateFlow<PlaybackPrefs> get() = state

    fun update(change: (PlaybackPrefs) -> PlaybackPrefs) {
        val next = change(state.value)
        prefs.edit {
            putString(KEY_AUDIO, next.audioLanguages)
            putString(KEY_SUBS, next.subtitleLanguages)
            putString(KEY_MODE, next.subtitleMode.id)
            putString(KEY_SIZE, next.subtitleSize.id)
            putInt(KEY_BACKGROUND, next.subtitleBackground)
            putBoolean(KEY_AUTOPLAY, next.autoplayNext)
        }
        state.value = next
    }

    private fun load(): PlaybackPrefs {
        val d = PlaybackPrefs()
        return PlaybackPrefs(
            audioLanguages = prefs.getString(KEY_AUDIO, null) ?: d.audioLanguages,
            subtitleLanguages = prefs.getString(KEY_SUBS, null) ?: d.subtitleLanguages,
            subtitleMode = SubtitleMode.entries.firstOrNull { it.id == prefs.getString(KEY_MODE, null) } ?: d.subtitleMode,
            subtitleSize = SubtitleSize.entries.firstOrNull { it.id == prefs.getString(KEY_SIZE, null) } ?: d.subtitleSize,
            subtitleBackground = prefs.getInt(KEY_BACKGROUND, d.subtitleBackground).takeIf { it in PlaybackPrefs.BACKGROUNDS } ?: d.subtitleBackground,
            autoplayNext = prefs.getBoolean(KEY_AUTOPLAY, d.autoplayNext),
        )
    }

    private companion object {
        const val KEY_AUDIO = "audio_languages"
        const val KEY_SUBS = "subtitle_languages"
        const val KEY_MODE = "subtitle_mode"
        const val KEY_SIZE = "subtitle_size"
        const val KEY_BACKGROUND = "subtitle_background"
        const val KEY_AUTOPLAY = "autoplay_next"
    }
}
