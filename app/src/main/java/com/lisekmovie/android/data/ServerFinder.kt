package com.lisekmovie.android.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import kotlin.coroutines.resume

/**
 * Listens for servers on the local network. Networks and devices that block multicast
 * just never report one.
 */
class ServerFinder(private val context: Context) {
    /** Announcements as they come in; the search runs while the flow is collected. */
    fun announcements(): Flow<Announcement> = callbackFlow {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsd == null) {
            close()
            return@callbackFlow
        }
        // Many TV boxes drop multicast packets unless an app holds this lock.
        val lock = runCatching {
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.createMulticastLock("lisekmovie-discovery")
                ?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }.getOrNull()

        // Resolved one at a time: Android refuses a second request while one is running.
        val waiting = Channel<NsdServiceInfo>(MAX_WAITING)
        launch {
            for (service in waiting) {
                val resolved = resolve(nsd, service) ?: continue
                val txt = resolved.attributes.orEmpty()
                    .mapNotNull { (key, value) -> value?.let { key.lowercase() to String(it, Charsets.UTF_8) } }
                    .toMap()
                Announcement.read(resolved.serviceName, addressesOf(resolved), resolved.port, txt)?.let { send(it) }
            }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                waiting.trySend(service)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.i(TAG, "searching the local network is not available ($errorCode)")
                close()
            }

            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure {
                Log.i(TAG, "searching the local network failed", it)
                close()
            }
        awaitClose {
            // Throws when the search never started.
            runCatching { nsd.stopServiceDiscovery(listener) }
            runCatching { lock?.release() }
            waiting.close()
        }
    }

    private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? {
        repeat(RESOLVE_TRIES) { attempt ->
            if (attempt > 0) delay(RETRY_MS)
            withTimeoutOrNull(RESOLVE_MS) { resolveOnce(nsd, service) }?.let { return it }
        }
        return null
    }

    // The replacement (registerServiceInfoCallback) needs Android 14; this works on all versions.
    @Suppress("DEPRECATION")
    private suspend fun resolveOnce(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? =
        suspendCancellableCoroutine { done ->
            val listener = object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (done.isActive) done.resume(info)
                }

                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (done.isActive) done.resume(null)
                }
            }
            runCatching { nsd.resolveService(service, listener) }
                .onFailure { if (done.isActive) done.resume(null) }
        }

    @Suppress("DEPRECATION")
    private fun addressesOf(service: NsdServiceInfo): List<InetAddress> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.hostAddresses
        } else {
            listOfNotNull(service.host)
        }

    private companion object {
        const val TAG = "ServerFinder"
        const val SERVICE_TYPE = "_lisek._tcp"
        const val MAX_WAITING = 32
        const val RESOLVE_TRIES = 3
        const val RESOLVE_MS = 8_000L
        const val RETRY_MS = 500L
    }
}
