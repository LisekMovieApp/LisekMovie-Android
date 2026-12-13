package com.lisekmovie.android.player

import android.content.Context
import com.lisekmovie.android.R
import com.lisekmovie.android.data.AudioTrack
import com.lisekmovie.android.data.SubtitleTrack
import java.util.Locale

/** Stream quality of the web player (`lib/player/quality.ts`): a height and a bitrate cap. */
enum class Quality(val id: String, val maxHeight: Int?, val maxBitrateKbps: Int?) {
    Original("original", null, null),
    P1440("1440p", 1440, 16_000),
    P1080("1080p", 1080, 8_000),
    P720("720p", 720, 4_000),
    P480("480p", 480, 2_000),
    P360("360p", 360, 1_000),
    P144("144p", 144, 300),
    ;

    fun label(context: Context): String =
        if (this == Original) context.getString(R.string.quality_original) + " (" + context.getString(R.string.quality_original_hint) + ")" else id

    companion object {
        private const val PREFS = "lisek_player"
        private const val KEY = "quality"

        /** The qualities worth offering for a file [sourceHeight] tall (no upscaling). */
        fun offered(sourceHeight: Int?): List<Quality> =
            entries.filter { it.maxHeight == null || sourceHeight == null || it.maxHeight < sourceHeight }

        /** The choice is remembered on this device, as the web panel keeps it per browser. */
        fun saved(context: Context): Quality {
            val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.id == id } ?: Original
        }

        fun save(context: Context, quality: Quality) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, quality.id).apply()
        }
    }
}

/** "Polski · AC3 · 6 kan." for the audio list. */
/** "Polski", from an ISO code; null for none or "und". */
fun languageName(context: Context, code: String?): String? = code?.takeIf { it.isNotBlank() && it != "und" }?.let {
    // The app's language, not the phone's: Android puts the default locale back at will.
    val locale = context.resources.configuration.locales[0]
    Locale.forLanguageTag(it).getDisplayLanguage(locale).takeIf { name -> name.isNotBlank() && name != it }
        ?.replaceFirstChar { c -> c.titlecase(locale) } ?: it
}

/** "Polski · SRT · Wymuszone", like the web `subtitleOptionLabel`. */
fun SubtitleTrack.label(context: Context): String {
    val language = languageName(context, language)
    return listOfNotNull(
        title?.takeIf { it.isNotBlank() } ?: language ?: id,
        language?.takeIf { title?.isNotBlank() == true && !title.contains(it, ignoreCase = true) },
        codec?.uppercase(Locale.ROOT),
        if (forced) context.getString(R.string.forced_track) else null,
        if (isDefault) context.getString(R.string.default_track) else null,
    ).joinToString(" · ")
}

fun AudioTrack.label(context: Context): String {
    val language = languageName(context, language)
    val parts = listOfNotNull(
        title?.takeIf { it.isNotBlank() } ?: language ?: "#$index",
        language?.takeIf { title?.isNotBlank() == true && !title.contains(it, ignoreCase = true) },
        codec?.uppercase(Locale.ROOT),
        channels?.let { context.getString(R.string.channels, it) },
        if (isDefault) context.getString(R.string.default_track) else null,
    )
    return parts.joinToString(" · ")
}
