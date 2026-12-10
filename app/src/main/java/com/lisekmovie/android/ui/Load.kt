package com.lisekmovie.android.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** State of one screen's data. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Failed(val error: Throwable) : Load<Nothing>
}

/**
 * Loads a screen's data once and keeps it while the screen is on the back
 * stack, so going back does not reload it (and the focus/scroll position stays).
 */
class LoadViewModel<T>(private val loader: suspend () -> T) : ViewModel() {
    private val mutable = MutableStateFlow<Load<T>>(Load.Loading)
    val state: StateFlow<Load<T>> get() = mutable

    init {
        reload()
    }

    fun reload(silent: Boolean = false) {
        if (!silent) mutable.value = Load.Loading
        viewModelScope.launch {
            mutable.value = try {
                Load.Ok(loader())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (silent && mutable.value is Load.Ok) return@launch
                Load.Failed(e)
            }
        }
    }
}

@Composable
inline fun <reified T> rememberLoad(key: String, noinline loader: suspend () -> T): LoadViewModel<T> =
    viewModel(key = key) { LoadViewModel(loader) }

/** User-facing message for an API error (status first, `error_code` second). */
@StringRes
fun errorMessage(error: Throwable): Int {
    val e = error as? ApiException ?: return R.string.error_generic
    return when {
        e.certificate is com.lisekmovie.android.data.CertificateIssue.Changed -> R.string.error_certificate_changed
        e.certificate != null -> R.string.error_certificate_untrusted
        e.status == 0 -> R.string.error_connect
        e.code == "invalid_credentials" -> R.string.error_invalid_credentials
        e.status == 429 -> R.string.error_too_many_attempts
        e.status == 503 || e.code == "server_not_ready" -> R.string.error_server_not_ready
        e.code == "password_change_required" -> R.string.error_password_change
        e.code == "decode" -> R.string.error_not_lisek
        else -> R.string.error_generic
    }
}
