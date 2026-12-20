package com.lisekmovie.android.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether this device has a network, and a signal each time one comes back, so
 * failed screens and a broken stream can try again at once.
 */
object NetworkState {
    private val onlineState = MutableStateFlow(true)
    private val backFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val online: StateFlow<Boolean> get() = onlineState

    /** Emits when a network becomes available again. */
    val back: SharedFlow<Unit> get() = backFlow

    fun start(context: Context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        onlineState.value = connectivity.activeNetwork != null
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !onlineState.value
                    onlineState.value = true
                    if (wasOffline) backFlow.tryEmit(Unit)
                }

                // The default network is gone. activeNetwork may still name it here, so do not
                // ask it; a replacement network arrives through onAvailable.
                override fun onLost(network: Network) {
                    onlineState.value = false
                }
            })
        }
    }
}
