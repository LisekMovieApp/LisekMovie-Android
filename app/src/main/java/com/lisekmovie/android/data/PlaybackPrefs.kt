package com.lisekmovie.android.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** Subtitle text size of the web player (`small`, `medium`, `large`). */
enum class SubtitleSize(val id: String, val scale: Float) {
    Small("small", 0.78f),
    Medium("medium", 1f),
    Large("large", 1.26f),
}

/**
 * Video player choices kept on this device, as the web player keeps them per browser:
 * the subtitles picked last, their size and background. They are changed in the player
 * itself. Quality lives in [com.lisekmovie.android.player.Quality].
 */
data class PlaybackPrefs(
    /** Language of the subtitles picked last; "" turned off; null: as the file marks them. */
    val subtitleLanguage: String? = null,
    val subtitleSize: SubtitleSize = SubtitleSize.Medium,
    /** Opacity of the box behind subtitles, in percent (one of [BACKGROUNDS]). */
    val subtitleBackground: Int = 25,
) {
    companion object {
        /** Audio languages asked for when a file has several, in order. */
        val AUDIO_LANGUAGES = listOf("pol", "eng")
        val BACKGROUNDS = listOf(0, 25, 50, 75, 100)

        /**
         * The audio stream to ask for: the first preferred language the file has, unless
         * the server's choice already speaks one of them at least as preferred.
         * Null keeps the server's choice.
         */
        fun pickAudio(tracks: List<AudioTrack>, selected: Int?, wanted: List<String> = AUDIO_LANGUAGES): Int? {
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
            putString(KEY_SUBS, next.subtitleLanguage)
            putString(KEY_SIZE, next.subtitleSize.id)
            putInt(KEY_BACKGROUND, next.subtitleBackground)
        }
        state.value = next
    }

    private fun load(): PlaybackPrefs {
        val d = PlaybackPrefs()
        return PlaybackPrefs(
            subtitleLanguage = prefs.getString(KEY_SUBS, null),
            subtitleSize = SubtitleSize.entries.firstOrNull { it.id == prefs.getString(KEY_SIZE, null) } ?: d.subtitleSize,
            subtitleBackground = prefs.getInt(KEY_BACKGROUND, d.subtitleBackground).takeIf { it in PlaybackPrefs.BACKGROUNDS } ?: d.subtitleBackground,
        )
    }

    private companion object {
        const val KEY_SUBS = "subtitle_language"
        const val KEY_SIZE = "subtitle_size"
        const val KEY_BACKGROUND = "subtitle_background"
    }
}
