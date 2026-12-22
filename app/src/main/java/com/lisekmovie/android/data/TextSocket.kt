package com.lisekmovie.android.data

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** One WebSocket connection to the server, read frame by frame; [hello] is its first frame. */
internal class TextSocket(http: OkHttpClient, url: HttpUrl, hello: String) {
    private val frames = Channel<String>(64)
    private val socket = http.newWebSocket(
        Request.Builder().url(url).build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(hello)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                frames.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                frames.close()
            }
        },
    )

    /** The next frame; null when the connection is gone or says nothing for [patienceMs]. */
    suspend fun next(patienceMs: Long): String? = try {
        withTimeout(patienceMs) { frames.receiveCatching() }.getOrNull()
    } catch (_: TimeoutCancellationException) {
        null
    }

    fun send(text: String) {
        socket.send(text)
    }

    fun close() {
        socket.close(1000, null)
    }
}
