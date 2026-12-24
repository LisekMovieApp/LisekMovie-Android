package com.lisekmovie.android.data

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/*
 * Watching together (server feature `syncplay`): a room plays one film or episode for
 * everyone in it. Play, pause and seek of any member reach every other player, and the
 * server repeats the room's state every 10 seconds, so players that drifted apart are
 * brought back together.
 */

@Serializable
data class RoomRequest(@SerialName("item_id") val itemId: String, val position: Double)

@Serializable
data class RoomCreated(val code: String = "")

@Serializable
data class RoomMember(val username: String = "")

/** A room, its members and where it is. */
@Serializable
data class Room(
    val code: String = "",
    @SerialName("item_id") val itemId: String = "",
    val title: String = "",
    val members: List<RoomMember> = emptyList(),
    val playing: Boolean = false,
    val position: Double = 0.0,
)

enum class RoomAction(val wire: String) { Play("play"), Pause("pause"), Seek("seek") }

/** Why the room cannot be entered. There is no use in trying again. */
enum class RoomRefusal { NotFound, Full, SignedOut }

sealed interface RoomEvent {
    /** In the room (also after a lost connection). */
    data class Joined(val room: Room) : RoomEvent
    data class Members(val names: List<String>) : RoomEvent

    /** Another member did this. */
    data class Did(val action: RoomAction, val position: Double, val by: String) : RoomEvent
    data class State(val playing: Boolean, val position: Double) : RoomEvent

    /** The connection is gone and is tried again. */
    data object Lost : RoomEvent
    data class Refused(val why: RoomRefusal) : RoomEvent
}

object Together {
    const val FEATURE = "syncplay"

    /** Letters and digits of a room code: without `I`, `O`, `0` and `1`. */
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 6
    private const val NAME_CHARS = 40

    /** How far (seconds) a player may drift before it is corrected; less when somebody has just done something. */
    private const val DRIFT = 2.5
    private const val DRIFT_ON_COMMAND = 0.75

    /** A code as people type it (case, spaces and dashes do not matter), or the whole link to a room. */
    fun normalizeCode(typed: String): String? {
        val text = typed.trim()
        val from = text.lastIndexOf(PATH)
        val code = (if (from < 0) text else text.substring(from + PATH.length).takeWhile { it !in "/?#" })
            .filter { !it.isWhitespace() && it != '-' }
            .map { if (it in 'a'..'z') it - 32 else it }
            .joinToString("")
        return code.takeIf { it.length == CODE_LENGTH && it.all { c -> c in CODE_ALPHABET } }
    }

    /** The link's path; the web page opens its player in this room. */
    fun path(code: String): String = PATH + code

    fun outOfStep(here: Double, there: Double, commanded: Boolean): Boolean =
        abs(here - there) > if (commanded) DRIFT_ON_COMMAND else DRIFT

    fun login(token: String, code: String): String = buildJsonObject {
        put("token", token)
        put("code", code)
    }.toString()

    /** What the user of this player did, at [position] seconds. */
    fun did(action: RoomAction, position: Double): String = buildJsonObject {
        put("type", action.wire)
        put("position", position.coerceAtLeast(0.0))
    }.toString()

    /** Null for what this version does not know, or a position that is none. */
    fun read(text: String): RoomEvent? {
        val frame = runCatching { ApiClient.json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        fun word(key: String) = (frame[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val position = (frame["position"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            ?.takeIf { it.isFinite() && it >= 0 }
        return when (word("type")) {
            "joined" -> room(frame)?.takeIf { position != null }?.let(RoomEvent::Joined)
            "members" -> room(frame)?.let { RoomEvent.Members(names(it)) }
            "command" -> {
                val action = RoomAction.entries.firstOrNull { it.wire == word("action") } ?: return null
                RoomEvent.Did(action, position ?: return null, PlainText.line(word("by"), NAME_CHARS))
            }
            "state" -> {
                val playing = (frame["playing"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: return null
                RoomEvent.State(playing, position ?: return null)
            }
            "error" -> RoomEvent.Refused(
                when (word("code")) {
                    "room_full" -> RoomRefusal.Full
                    "unauthorized" -> RoomRefusal.SignedOut
                    else -> RoomRefusal.NotFound
                },
            )
            else -> null
        }
    }

    fun names(room: Room): List<String> = room.members.map { PlainText.line(it.username, NAME_CHARS) }

    private fun room(frame: JsonObject): Room? = runCatching { ApiClient.json.decodeFromJsonElement<Room>(frame) }.getOrNull()

    private const val PATH = "/together/"
}

/** One member's connection to a room. */
class RoomSocket(
    http: OkHttpClient,
    private val session: () -> Session?,
    /** Any signed-in call: renews a token that has expired; the socket cannot. */
    private val checkSession: suspend () -> Unit,
    private val code: String,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    // A dead connection (the phone changed networks) is noticed by its silence.
    private val http = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()

    /** Set while this member is in the room. */
    @Volatile
    private var joined: TextSocket? = null

    /** Tells the room; without a connection there is nobody to tell, and the room's state counts later. */
    fun did(action: RoomAction, position: Double) {
        if (position.isFinite()) joined?.send(Together.did(action, position))
    }

    /** Stays in the room until cancelled or until the room refuses this member. */
    suspend fun stay(hear: suspend (RoomEvent) -> Unit) {
        var tries = 0
        var renewed = false
        while (true) {
            val refusal = try {
                checkSession()
                connection {
                    if (it is RoomEvent.Joined) tries = 0
                    hear(it)
                }
            } catch (e: ApiException) {
                if (e.isUnauthorized) return hear(RoomEvent.Refused(RoomRefusal.SignedOut))
                null
            }
            // The token may have been renewed by another call just before the first frame.
            if (refusal == RoomRefusal.SignedOut && !renewed) {
                renewed = true
                continue
            }
            if (refusal != null) return hear(RoomEvent.Refused(refusal))
            renewed = false
            hear(RoomEvent.Lost)
            wait(DELAYS[tries.coerceAtMost(DELAYS.size - 1)] * 1000)
            tries++
        }
    }

    /** Null: the connection was lost. */
    private suspend fun connection(hear: suspend (RoomEvent) -> Unit): RoomRefusal? {
        val session = session() ?: return RoomRefusal.SignedOut
        val socket = TextSocket(http, ApiClient.join(session.baseUrl, "api/syncplay/socket"), Together.login(session.token, code))
        try {
            var patience = HELLO_MS
            while (true) {
                val event = Together.read(socket.next(patience) ?: return null) ?: continue
                if (event is RoomEvent.Refused) return event.why
                if (event is RoomEvent.Joined) {
                    patience = SILENCE_MS
                    joined = socket
                }
                hear(event)
            }
        } finally {
            joined = null
            socket.close()
        }
    }

    private companion object {
        val DELAYS = longArrayOf(1, 2, 4, 8, 15)

        /** The first answer comes within this time. */
        const val HELLO_MS = 15_000L

        /** The state comes every 10 seconds. */
        const val SILENCE_MS = 45_000L
    }
}
