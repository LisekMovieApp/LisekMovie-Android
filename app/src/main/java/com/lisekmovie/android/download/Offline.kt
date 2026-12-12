package com.lisekmovie.android.download

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.Download
import com.lisekmovie.android.data.DownloadStatus
import com.lisekmovie.android.data.DownloadStore
import com.lisekmovie.android.data.FlagsRequest
import com.lisekmovie.android.data.PlaybackProgress
import com.lisekmovie.android.data.StartRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Offline viewing on phones: films and episodes saved on the device with the
 * server's own download API (no server change), played without a connection,
 * and the position sent back to the server once it can be reached again.
 */
class Offline(private val app: LisekApp) {
    val store = DownloadStore(app)

    private val syncLock = Mutex()

    /** Starts watching the network: queued downloads and unsent positions go on when it is back. */
    fun start() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    resumeWaiting()
                    syncSoon()
                }
            })
        }
    }

    /** Saves [download] (a new entry) and starts the download service. */
    fun enqueue(download: Download) {
        val existing = store.get(download.itemId, download.serverId)
        if (existing == null) {
            store.add(download.copy(addedAt = System.currentTimeMillis()))
        } else if (existing.status == DownloadStatus.Failed || existing.status == DownloadStatus.Waiting) {
            store.update(existing.itemId, existing.serverId) { it.copy(status = DownloadStatus.Queued, error = null) }
        }
        kick()
    }

    /** Tries a failed or waiting download again. */
    fun retry(d: Download) {
        store.update(d.itemId, d.serverId) { it.copy(status = DownloadStatus.Queued, error = null) }
        kick()
    }

    /** Stops a download (if running) and deletes its files. */
    fun delete(d: Download) {
        store.remove(d.itemId, d.serverId)
    }

    /** Downloads that lost the connection are queued again. */
    fun resumeWaiting() {
        store.all.value.filter { it.status == DownloadStatus.Waiting }.forEach { d ->
            store.update(d.itemId, d.serverId) { it.copy(status = DownloadStatus.Queued) }
        }
        kick()
    }

    /** Starts the download service when the signed-in server has queued downloads. */
    fun kick() {
        val server = app.session.value?.server?.id ?: return
        if (store.all.value.none { it.serverId == server && it.status == DownloadStatus.Queued }) return
        val intent = Intent(app, DownloadService::class.java)
        // Android 12+ refuses a foreground service started from the background: the
        // downloads then go on the next time the app is opened.
        runCatching { ContextCompat.startForegroundService(app, intent) }
    }

    /** The offline player's position (saved on the device, sent to the server later). */
    fun savePosition(itemId: String, serverId: String, positionSeconds: Double, durationSeconds: Double?, ended: Boolean) {
        store.update(itemId, serverId) {
            it.copy(
                positionSeconds = if (ended) 0.0 else positionSeconds,
                durationSeconds = durationSeconds?.takeIf { d -> d > 0 } ?: it.durationSeconds,
                watched = ended,
                pendingSync = true,
            )
        }
    }

    fun syncSoon() {
        app.appScope.launch { sync() }
    }

    /**
     * Sends the positions watched offline to the signed-in server: a playback session
     * started at the position and stopped at once (the server keeps it as the resume
     * point), or "watched" for a finished one. Stops at the first connection error.
     */
    suspend fun sync() = syncLock.withLock {
        val server = app.session.value?.server?.id ?: return@withLock
        if (!pushPositions(server)) return@withLock
        // Watched elsewhere (online, another device): offline play starts from the newer place.
        val mine = store.all.value.filter { it.serverId == server && !it.pendingSync }
        if (mine.isEmpty()) return@withLock
        val states = try {
            app.api.watchList().associateBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withLock
        }
        for (d in mine) {
            val state = states[d.itemId] ?: continue
            store.update(d.itemId, d.serverId) {
                if (it.pendingSync) it else it.copy(
                    positionSeconds = state.positionSeconds,
                    durationSeconds = state.durationSeconds?.takeIf { s -> s > 0 } ?: it.durationSeconds,
                    watched = state.watched,
                )
            }
        }
    }

    /** Sends unsent offline positions; false when the server could not be reached. */
    private suspend fun pushPositions(server: String): Boolean {
        for (d in store.all.value.filter { it.pendingSync && it.serverId == server }) {
            try {
                if (d.watched) {
                    app.api.setState(d.itemId, FlagsRequest(watched = true))
                } else {
                    val session = app.api.startPlayback(
                        d.itemId,
                        StartRequest(client = Capabilities.detect(app), startPositionSeconds = d.positionSeconds),
                    )
                    app.api.reportProgress(
                        PlaybackProgress(
                            sessionId = session.sessionId,
                            positionSeconds = d.positionSeconds,
                            durationSeconds = d.durationSeconds ?: session.durationSeconds ?: 0.0,
                            paused = true,
                            event = "stop",
                        ),
                    )
                }
                store.update(d.itemId, d.serverId) { it.copy(pendingSync = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                // Not reachable or signed out: try again later. Gone from the server: nothing to send.
                if (e.status == 0 || e.status == 401) return false
                if (e.status == 404 || e.status == 403) store.update(d.itemId, d.serverId) { it.copy(pendingSync = false) }
            } catch (e: Exception) {
                return false
            }
        }
        return true
    }

    companion object {
        /** Downloads are for phones and tablets; the TV streams. */
        fun available(context: Context): Boolean = !Capabilities.isTv(context)
    }
}
