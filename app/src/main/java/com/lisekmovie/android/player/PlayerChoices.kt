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

/**
 * Whether a lower quality is no use: the server opened it twice and it broke each time before
 * the first picture (seen with E-AC-3 sound).
 */
internal fun givesNoPicture(deadStarts: Int, quality: Quality): Boolean = deadStarts >= 2 && quality != Quality.Original

/** "Polski", from an ISO code; null for none or "und". */
fun languageName(context: Context, code: String?): String? = code?.takeIf { it.isNotBlank() && it != "und" }?.let {
    // The app's language, not the phone's: Android puts the default locale back at will.
    val locale = context.resources.configuration.locales[0]
    Locale.forLanguageTag(it).getDisplayLanguage(locale).takeIf { name -> name.isNotBlank() && name != it }
        ?.replaceFirstChar { c -> c.titlecase(locale) } ?: it
}

/**
 * Whether a track's [title] only names its [language] again, in any of the usual ways:
 * "Polish", "pol", "pol - polski". [locale] is the app's language.
 */
internal fun repeatsLanguage(title: String, language: String?, locale: Locale): Boolean {
    val code = language?.takeIf { it.isNotBlank() && it != "und" } ?: return title.equals(language, ignoreCase = true)
    val tag = Locale.forLanguageTag(code)
    val iso3 = runCatching { tag.isO3Language }.getOrNull().orEmpty()
    // "pol" and "pl" are one language: take the short code too.
    val short = Locale.getISOLanguages().firstOrNull { it == tag.language || Locale.forLanguageTag(it).isO3Language == iso3 }
    val own = short?.let(Locale::forLanguageTag) ?: tag
    val names = listOf(
        code, tag.language, iso3, short.orEmpty(),
        own.getDisplayLanguage(locale), own.getDisplayLanguage(Locale.ENGLISH), own.getDisplayLanguage(own),
    ).flatMap(::words).toSet()
    val said = words(title)
    return said.isNotEmpty() && names.containsAll(said)
}

private fun words(text: String) = text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }

/** "Polski · SRT · Wymuszone", like the web `subtitleOptionLabel`. */
fun SubtitleTrack.label(context: Context): String {
    val title = title?.takeIf { it.isNotBlank() && !repeatsLanguage(it, language, context.resources.configuration.locales[0]) }
    val language = languageName(context, language)
    return listOfNotNull(
        title ?: language ?: id,
        language?.takeIf { title != null && !title.contains(it, ignoreCase = true) },
        codec?.uppercase(Locale.ROOT),
        if (forced) context.getString(R.string.forced_track) else null,
        if (isDefault) context.getString(R.string.default_track) else null,
    ).joinToString(" · ")
}

fun AudioTrack.label(context: Context): String {
    val title = title?.takeIf { it.isNotBlank() && !repeatsLanguage(it, language, context.resources.configuration.locales[0]) }
    val language = languageName(context, language)
    val parts = listOfNotNull(
        title ?: language ?: "#$index",
        language?.takeIf { title != null && !title.contains(it, ignoreCase = true) },
        codec?.uppercase(Locale.ROOT),
        channels?.let { context.getString(R.string.channels, it) },
        if (isDefault) context.getString(R.string.default_track) else null,
    )
    return parts.joinToString(" · ")
}
