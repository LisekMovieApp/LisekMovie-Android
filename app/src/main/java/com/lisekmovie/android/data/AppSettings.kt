package com.lisekmovie.android.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Device settings of the app (not of an account). Both update switches default to on, as on desktop. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val checkState = MutableStateFlow(prefs.getBoolean(KEY_CHECK, true))
    private val autoState = MutableStateFlow(prefs.getBoolean(KEY_AUTO, true))

    /** Look for a new version at start and every few hours. */
    val checkUpdates: StateFlow<Boolean> get() = checkState

    /** Download a new version in the background as soon as it is found. */
    val autoUpdate: StateFlow<Boolean> get() = autoState

    fun setCheckUpdates(value: Boolean) {
        prefs.edit { putBoolean(KEY_CHECK, value) }
        checkState.value = value
    }

    fun setAutoUpdate(value: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO, value) }
        autoState.value = value
    }

    private companion object {
        const val KEY_CHECK = "check_updates"
        const val KEY_AUTO = "auto_update"
    }
}
