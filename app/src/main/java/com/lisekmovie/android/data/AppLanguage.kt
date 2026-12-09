package com.lisekmovie.android.data

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/**
 * The interface language, as in the web panel: the signed-in account's `ui_language`,
 * else the device language when the app has it, else Polish.
 *
 * It is applied to each activity's resources (see [wrap]), so every screen, dialog
 * and the player's own controls use it, on every Android version the app supports.
 */
object AppLanguage {
    private const val PREFS = "lisek_language"
    private const val KEY_ACCOUNT = "account"
    private val supported = setOf("pl", "en")
    private const val FALLBACK = "pl"

    /** Language tag to use now ("pl" or "en"). */
    fun current(context: Context): String {
        val account = prefs(context).getString(KEY_ACCOUNT, null)
        if (account in supported) return account!!
        val device = Resources.getSystem().configuration.locales[0].language
        return if (device in supported) device else FALLBACK
    }

    /**
     * Remembers the account's language. True when the language in use changed,
     * so open screens must be recreated.
     */
    fun setAccount(context: Context, language: String?): Boolean {
        val before = current(context)
        val value = language?.lowercase()?.substringBefore('-')?.takeIf { it in supported }
        prefs(context).edit().apply { if (value == null) remove(KEY_ACCOUNT) else putString(KEY_ACCOUNT, value) }.apply()
        return current(context) != before
    }

    /** [base] with its resources in the current language; call from `attachBaseContext`. */
    fun wrap(base: Context): Context {
        val locale = Locale.forLanguageTag(current(base))
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
