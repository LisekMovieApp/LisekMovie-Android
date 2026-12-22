package com.lisekmovie.android.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.ConnectionProblem
import com.lisekmovie.android.data.NetworkState
import com.lisekmovie.android.data.isTemporary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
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
class LoadViewModel<T>(private val loader: suspend () -> T, initialTick: Int = 0) : ViewModel() {
    private val resume = ResumeRefresh(initialTick)
    private var activeLoad: Job? = null

    fun onResumeTick(tick: Int) {
        if (resume.shouldRefresh(tick)) reload(silent = true)
    }

    private val mutable = MutableStateFlow<Load<T>>(Load.Loading)
    val state: StateFlow<Load<T>> get() = mutable

    /** Tries a load that failed for a passing reason again by itself. */
    private var retry: Job? = null

    init {
        reload()
    }

    fun reload(silent: Boolean = false) {
        retry?.cancel()
        activeLoad?.cancel()
        if (!silent) mutable.value = Load.Loading
        activeLoad = viewModelScope.launch {
            mutable.value = try {
                Load.Ok(loader())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (silent && mutable.value is Load.Ok) return@launch
                if (e.isTemporary()) retrySoon()
                Load.Failed(e)
            }
        }
    }

    /** Again after [AUTO_RETRY_MS], or at once when the network comes back. */
    private fun retrySoon() {
        retry = viewModelScope.launch {
            kotlinx.coroutines.withTimeoutOrNull(AUTO_RETRY_MS) { NetworkState.back.first() }
            if (mutable.value is Load.Failed) reload(silent = true)
        }
    }

    private companion object {
        const val AUTO_RETRY_MS = 10_000L
    }
}

/** A newly created screen already loads the current data in init. */
internal class ResumeRefresh(private var lastTick: Int) {
    fun shouldRefresh(tick: Int): Boolean {
        val changed = tick > 0 && tick != lastTick
        lastTick = tick
        return changed
    }
}

@Composable
inline fun <reified T> rememberLoad(
    key: String,
    resumeTick: Int = 0,
    noinline loader: suspend () -> T,
): LoadViewModel<T> {
    val model = viewModel<LoadViewModel<T>>(key = key) { LoadViewModel(loader, resumeTick) }
    LaunchedEffect(model, resumeTick) { model.onResumeTick(resumeTick) }
    return model
}

/** User-facing message for an API error (status first, `error_code` second). */
@StringRes
fun errorMessage(error: Throwable): Int {
    val e = error as? ApiException ?: return R.string.error_generic
    return when {
        e.certificate is com.lisekmovie.android.data.CertificateIssue.Changed -> R.string.error_certificate_changed
        e.certificate != null -> R.string.error_certificate_untrusted
        e.status == 0 -> when (e.problem) {
            ConnectionProblem.NoNetwork -> R.string.error_no_network
            ConnectionProblem.NameNotFound -> R.string.error_name_not_found
            ConnectionProblem.Refused -> R.string.error_server_stopped
            ConnectionProblem.NoAnswer -> R.string.error_no_answer
            null -> R.string.error_connect
        }
        e.code == "transcode_capacity_reached" -> R.string.error_server_busy
        e.code == "media_file_unavailable" -> R.string.error_file_unavailable
        e.code == "invalid_credentials" -> R.string.error_invalid_credentials
        e.status == 429 || e.code == "account_locked" -> R.string.error_too_many_attempts
        e.status == 503 || e.code == "server_not_ready" -> R.string.error_server_not_ready
        e.code == "password_change_required" -> R.string.error_password_change
        e.code == "decode" -> R.string.error_not_lisek
        else -> R.string.error_generic
    }
}

/** A text to show, with the time to wait when [text] names one. */
data class Message(@StringRes val text: Int, val waitSeconds: Long? = null)

@Composable
fun Message.text(): String =
    if (waitSeconds == null) stringResource(text) else stringResource(text, waitText(waitSeconds))

/** `45 s`, or whole minutes rounded up: `15 min`. */
fun waitText(seconds: Long): String = if (seconds < 60) "$seconds s" else "${(seconds + 59) / 60} min"

/** Too many attempts: with the time to wait, when the server gave it. */
fun limitMessage(error: Throwable): Message {
    val wait = (error as? ApiException)?.retryAfter ?: return Message(R.string.error_too_many_attempts)
    return Message(R.string.error_too_many_attempts_wait, wait)
}

/** The message for a failed sign-in: [errorMessage], and how long to wait after too many tries. */
fun loginError(error: Throwable): Message {
    val text = errorMessage(error)
    return if (text == R.string.error_too_many_attempts) limitMessage(error) else Message(text)
}
