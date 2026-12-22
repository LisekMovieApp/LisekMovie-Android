package com.lisekmovie.android.data

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Remote control from the administrator's panel (server feature `remote_commands`, protocol 1;
 * the server's docs/API_KLIENTOW.md, section 9). Commands come only through the notification
 * socket of the app's own session: never from links or intents.
 */

/** A message shown over everything, also over the player. Plain text. */
data class RemoteNotice(
    val title: String,
    val text: String,
    val warning: Boolean = false,
    /** Closes by itself after this time; 0: only by the user. */
    val seconds: Int,
    /** The video waits until the message is closed. */
    val pauseVideo: Boolean = false,
)

sealed interface RemoteCommand {
    data object Pause : RemoteCommand
    data object Resume : RemoteCommand
    data class Stop(val note: RemoteNotice?) : RemoteCommand

    /** Seconds forward (negative: back), never 0. */
    data class Seek(val seconds: Int) : RemoteCommand
    data class GotoHome(val note: RemoteNotice?) : RemoteCommand
    data class Message(val notice: RemoteNotice) : RemoteCommand
    data object Reload : RemoteCommand
}

/** What the app is doing after a command, or why it was not carried out. */
enum class RemoteOutcome(val ok: Boolean, val state: String?, val error: String? = null) {
    Paused(true, "paused"),
    Playing(true, "playing"),
    Stopped(true, "stopped"),
    Home(true, "home"),
    Shown(true, "shown"),
    Reloading(true, "reloading"),
    NothingPlaying(false, "idle", "nothing_playing"),
    Unsupported(false, null, "unsupported"),
    BadParameters(false, null, "bad_parameters"),
    Failed(false, null, "failed"),
}

/** A frame from the server. */
sealed interface RemoteFrame {
    data object Ready : RemoteFrame
    data object SignedOut : RemoteFrame

    /** A command, or null with the reason it is [refused]. */
    data class Command(val id: String, val command: RemoteCommand?, val refused: RemoteOutcome? = null) : RemoteFrame

    /** Something for others: library news, broken text. */
    data object Other : RemoteFrame
}

object RemoteProtocol {
    const val FEATURE = "remote_commands"

    /** The commands this app carries out, announced in the first frame. */
    val SUPPORTED = listOf("pause", "resume", "stop", "seek", "goto_home", "message", "reload")

    private const val VERSION = 1
    private const val MAX_SEEK = 3600
    private const val MAX_MESSAGE_SECONDS = 300
    private const val DEFAULT_MESSAGE_SECONDS = 10
    private const val NOTE_SECONDS = 8
    private val UUID = Regex("[0-9a-fA-F-]{36}")

    fun login(token: String, app: String): String = buildJsonObject {
        put("token", token)
        putJsonArray("remote") { SUPPORTED.forEach { add(it) } }
        put("app", app)
    }.toString()

    fun ack(id: String, outcome: RemoteOutcome): String = buildJsonObject {
        put("type", "remote_ack")
        put("id", id)
        put("ok", outcome.ok)
        outcome.state?.let { put("state", it) }
        outcome.error?.let { put("error", it) }
    }.toString()

    fun read(text: String): RemoteFrame {
        val frame = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return RemoteFrame.Other
        return when (frame.text("type")) {
            "ready" -> RemoteFrame.Ready
            "signed_out" -> RemoteFrame.SignedOut
            "remote_command" -> {
                // Without a proper id there is nothing to answer to.
                val id = frame.text("id")?.takeIf(UUID::matches) ?: return RemoteFrame.Other
                command(id, frame)
            }
            else -> RemoteFrame.Other
        }
    }

    private fun command(id: String, frame: JsonObject): RemoteFrame.Command {
        fun refuse(reason: RemoteOutcome) = RemoteFrame.Command(id, null, reason)
        if (frame.whole("v") != VERSION) return refuse(RemoteOutcome.Unsupported)
        val command = when (frame.text("command")) {
            "pause" -> RemoteCommand.Pause
            "resume" -> RemoteCommand.Resume
            "stop" -> RemoteCommand.Stop(note(frame))
            "seek" -> frame.whole("seconds")?.takeIf { it != 0 && abs(it) <= MAX_SEEK }?.let(RemoteCommand::Seek)
                ?: return refuse(RemoteOutcome.BadParameters)
            "goto_home" -> RemoteCommand.GotoHome(note(frame))
            "message" -> {
                val body = PlainText.lines(frame.text("text"), 500)
                val seconds = if (frame["duration_seconds"] == null) DEFAULT_MESSAGE_SECONDS else frame.whole("duration_seconds")
                if (body.isEmpty() || seconds == null) return refuse(RemoteOutcome.BadParameters)
                RemoteCommand.Message(
                    RemoteNotice(
                        title = PlainText.line(frame.text("title"), 80),
                        text = body,
                        warning = frame.text("level") == "warning",
                        seconds = seconds.coerceIn(0, MAX_MESSAGE_SECONDS),
                        pauseVideo = (frame["pause_video"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
                    ),
                )
            }
            "reload" -> RemoteCommand.Reload
            else -> return refuse(RemoteOutcome.Unsupported)
        }
        return RemoteFrame.Command(id, command)
    }

    /** "The administrator stopped playback", sent with another command. */
    private fun note(frame: JsonObject): RemoteNotice? = PlainText.line(frame.text("note"), 120)
        .takeIf { it.isNotEmpty() }
        ?.let { RemoteNotice(title = "", text = it, seconds = NOTE_SECONDS) }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Whole seconds; the server writes some of them as `20.0`. */
    private fun JsonObject.whole(key: String): Int? = (this[key] as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.doubleOrNull
        ?.takeIf { abs(it) < 1e9 }
        ?.roundToInt()
}

/** Ids of the last commands: one that comes again is not carried out twice. */
class SeenCommands(private val kept: Int = 256) {
    private val ids = ArrayDeque<String>()

    /** Whether this id is new. */
    fun add(id: String): Boolean {
        if (id in ids) return false
        if (ids.size == kept) ids.removeFirst()
        ids.addLast(id)
        return true
    }
}

/** The wait before the next try: 2, 4, 8… up to 60 seconds. */
class Backoff {
    private var tries = 0

    fun next(): Long {
        tries = (tries + 1).coerceAtMost(6)
        return (1L shl tries).coerceAtMost(60) * 1000
    }

    fun reset() {
        tries = 0
    }
}

/** Keeps the notification socket of one session open and hands over its commands. */
class RemoteSocket(
    http: OkHttpClient,
    private val session: () -> Session?,
    /** `/api/client/hello`. */
    private val hello: suspend (HttpUrl) -> ClientHello,
    /** Any signed-in call: renews an expired token, and ends the app's session when the server ended it. */
    private val checkSession: suspend () -> Unit,
    /** `android` or `androidtv`. */
    private val app: String,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    // A dead connection (the phone changed networks) is noticed by its silence.
    private val http = http.newBuilder().pingInterval(45, TimeUnit.SECONDS).build()
    private val seen = SeenCommands()

    private enum class End { Lost, Refused }

    /**
     * Listens until cancelled, until the session ends, or until the server turns out not to
     * have the feature. [carryOut] says what became of a command; the server waits about
     * 5 seconds for it.
     */
    suspend fun listen(carryOut: suspend (RemoteCommand) -> RemoteOutcome) {
        val backoff = Backoff()
        var known = false
        while (true) {
            val base = session()?.baseUrl ?: return
            try {
                if (!known) {
                    val answer = hello(base)
                    if (answer.product != "lisek-server" || RemoteProtocol.FEATURE !in answer.features) return
                    known = true
                }
                // Renews an expired token, and tells a session that has ended from one that
                // goes on with a newer token.
                checkSession()
                val started = System.nanoTime()
                val end = connection(base, backoff, carryOut)
                // The usual end after a token was renewed: go on at once.
                if (end == End.Refused && System.nanoTime() - started > QUICK_END_NS) continue
            } catch (e: ApiException) {
                if (e.isUnauthorized) return
                // Older servers: 404, or the web panel's page instead of JSON.
                if (!known && e.status in 200..499 && e.status != 429) return
            }
            wait(backoff.next())
        }
    }

    private suspend fun connection(base: HttpUrl, backoff: Backoff, carryOut: suspend (RemoteCommand) -> RemoteOutcome): End {
        val token = session()?.token ?: return End.Lost
        val frames = Channel<String>(64)
        val request = Request.Builder().url(ApiClient.join(base, "api/notifications/socket")).build()
        val socket = http.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(RemoteProtocol.login(token, app))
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
        try {
            var patience = HELLO_MS
            while (true) {
                val text = try {
                    withTimeout(patience) { frames.receiveCatching() }.getOrNull() ?: return End.Lost
                } catch (_: TimeoutCancellationException) {
                    return End.Lost
                }
                when (val frame = RemoteProtocol.read(text)) {
                    RemoteFrame.Ready -> {
                        patience = SILENCE_MS
                        backoff.reset()
                    }
                    RemoteFrame.SignedOut -> return End.Refused
                    is RemoteFrame.Command -> if (seen.add(frame.id)) {
                        val outcome = frame.command?.let { carryOut(it) } ?: frame.refused ?: RemoteOutcome.Failed
                        socket.send(RemoteProtocol.ack(frame.id, outcome))
                    }
                    RemoteFrame.Other -> Unit
                }
            }
        } finally {
            socket.close(1000, null)
        }
    }

    private companion object {
        /** The server says it is ready within this time. */
        const val HELLO_MS = 20_000L

        /** Without news the socket is opened again after this time; dead ones are found by pings. */
        const val SILENCE_MS = 30 * 60_000L
        const val QUICK_END_NS = 30_000_000_000L
    }
}
