package com.lisekmovie.android.update

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.lisekmovie.android.BuildConfig
import com.lisekmovie.android.data.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Where the update check stands (same steps as the desktop client). */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState

    /** A newer release; [installable] when it has this app's APK (and its checksum). */
    data class Available(val release: Release, val installable: Boolean) : UpdateState

    data class Downloading(val version: String, val received: Long, val total: Long) : UpdateState

    /** Downloaded and checked: Android's installer can open it. */
    data class Ready(val version: String, val file: File) : UpdateState

    data class Failed(val message: String) : UpdateState
}

/**
 * Checks GitHub Releases for a new version (at start, then every
 * [INTERVAL_MS] while the app runs), downloads its APK to `cache/updates`,
 * checks it against `SHA256SUMS` and hands it to Android's installer.
 */
class Updater(
    private val context: Context,
    http: OkHttpClient,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    private val client = ReleaseClient(http, "LisekMovie-Android/${BuildConfig.VERSION_NAME}")
    private val dir = File(context.cacheDir, "updates")
    private val busy = AtomicBoolean(false)
    private var loop: Job? = null

    private val stateFlow = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private val barFlow = MutableStateFlow(false)

    val state: StateFlow<UpdateState> get() = stateFlow

    /** The bar that announces a new version (hidden with "Later"). */
    val barVisible: StateFlow<Boolean> get() = barFlow

    /** Removes downloads from earlier runs and starts the periodic check when it is on. */
    fun start() {
        cleanup()
        applySettings()
    }

    /** Starts or stops the periodic check after the "check for updates" switch changed. */
    fun applySettings() {
        loop?.cancel()
        loop = null
        if (!settings.checkUpdates.value) return
        loop = scope.launch {
            while (isActive) {
                check(auto = true)
                delay(INTERVAL_MS)
            }
        }
    }

    fun hideBar() {
        barFlow.value = false
    }

    /** Looks for a new version; [auto] checks may download it and show the bar. */
    fun check(auto: Boolean = false) {
        when (stateFlow.value) {
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Ready -> return
            else -> Unit
        }
        if (!busy.compareAndSet(false, true)) return
        stateFlow.value = UpdateState.Checking
        scope.launch {
            var fetch: Release? = null
            try {
                val release = client.newerRelease(BuildConfig.VERSION_NAME)
                if (release == null) {
                    stateFlow.value = UpdateState.UpToDate
                    return@launch
                }
                val installable = installable(release)
                stateFlow.value = UpdateState.Available(release, installable)
                // As on desktop: an automatic download runs quietly and the bar shows
                // once it is ready; otherwise the bar offers the download.
                if (auto && installable && settings.autoUpdate.value) fetch = release else if (auto) barFlow.value = true
            } catch (e: CancellationException) {
                stateFlow.value = UpdateState.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update check failed", e)
                stateFlow.value = UpdateState.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                busy.set(false)
            }
            fetch?.let(::download)
        }
    }

    /** Downloads the release's APK and checks it; ends in [UpdateState.Ready] or [UpdateState.Failed]. */
    fun download(release: Release) {
        when (stateFlow.value) {
            is UpdateState.Downloading, is UpdateState.Ready -> return
            else -> Unit
        }
        if (!busy.compareAndSet(false, true)) return
        val asset = release.asset(apkName(release.version))
        if (asset == null) {
            busy.set(false)
            stateFlow.value = UpdateState.Failed("the release has no ${apkName(release.version)}")
            return
        }
        stateFlow.value = UpdateState.Downloading(release.version, 0, asset.size)
        scope.launch {
            try {
                val sums = client.checksums(release)
                val expected = sums?.get(asset.name)
                if (expected == null && !BuildConfig.UPDATE_ALLOW_UNVERIFIED) {
                    throw UpdateException(
                        if (sums == null) "the release has no $CHECKSUMS" else "$CHECKSUMS does not list ${asset.name}",
                    )
                }
                if (expected == null) Log.w(TAG, "debug build: installing ${asset.name} without a checksum")
                dir.mkdirs()
                val file = File(dir, asset.name)
                var shown = -1L
                client.download(asset, expected, file) { got, total ->
                    // About one update per percent (or per 256 KiB when the size is unknown).
                    val step = if (total > 0) total / 100 else 256L * 1024
                    if (got - shown >= step || got == total) {
                        shown = got
                        stateFlow.value = UpdateState.Downloading(release.version, got, total)
                    }
                }
                stateFlow.value = UpdateState.Ready(release.version, file)
                barFlow.value = true
            } catch (e: CancellationException) {
                stateFlow.value = UpdateState.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update download failed", e)
                stateFlow.value = UpdateState.Failed(e.message ?: e.javaClass.simpleName)
                // A download that failed (or did not match SHA256SUMS) is always reported.
                barFlow.value = true
            } finally {
                busy.set(false)
            }
        }
    }

    /**
     * Whether Android lets this app open the installer. From Android 8 the
     * user allows it once per app ("Install unknown apps"); before that the
     * installer itself asks.
     */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Settings page where the user allows this app to install updates. */
    fun unknownSourcesIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }

    /** Android's installer for a downloaded, checked APK. */
    fun installIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun installable(release: Release): Boolean {
        if (release.asset(apkName(release.version)) == null) return false
        return BuildConfig.UPDATE_ALLOW_UNVERIFIED || release.asset(CHECKSUMS) != null
    }

    /** Downloads are not kept between runs: a new start checks again. */
    private fun cleanup() {
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        private const val TAG = "Updater"

        /** How often a running app looks for a new version again. */
        const val INTERVAL_MS = 6L * 60 * 60 * 1000
    }
}
