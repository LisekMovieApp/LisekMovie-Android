package com.lisekmovie.android.player

import com.lisekmovie.android.data.RoomAction
import com.lisekmovie.android.data.Together
import kotlin.math.abs

/** What [RoomFollower] needs of a player; positions in seconds. */
interface FollowingPlayer {
    /** A stream is open, so a seek reaches it. */
    val open: Boolean
    val playing: Boolean
    val position: Double

    /** Null while unknown. */
    val duration: Double?
    fun seek(to: Double)
    fun play(on: Boolean)
}

/**
 * Keeps a player where its room is, and tells the room what the user does. Everything
 * that starts, stops or moves the player and does not come from the room counts as done
 * by the user: buttons, a phone call that takes the sound, the administrator's panel.
 */
class RoomFollower(
    private val player: FollowingPlayer,
    private val tell: (RoomAction, Double) -> Unit,
    private val clock: () -> Long,
) {
    /** Where the room is; it moves on by itself while playing. */
    private class Place(val playing: Boolean, val position: Double, val at: Long)

    private var place: Place? = null

    /** The player waits, paused, until it is known where the room is. */
    private var held = false

    /** A new stream: it has not been brought to the room's place yet. */
    private var fresh = true
    private var correctedAt: Long? = null
    private var seekingTo: Double? = null

    /** Whether a stream that opens now plays at once. */
    fun opening(): Boolean {
        fresh = true
        held = place == null
        return place?.playing == true
    }

    /** The stream is ready (first time, or after buffering). */
    fun ready() {
        val first = fresh
        fresh = false
        follow(first)
    }

    /** The room is there; [commanded]: somebody has just done something, so small differences count too. */
    fun be(playing: Boolean, position: Double, commanded: Boolean) {
        place = Place(playing, position, clock())
        held = false
        follow(commanded)
    }

    fun did(action: RoomAction, position: Double) = be(
        when (action) {
            RoomAction.Play -> true
            RoomAction.Pause -> false
            RoomAction.Seek -> place?.playing ?: player.playing
        },
        position,
        commanded = true,
    )

    /** Out of the room for now (another app is in front): nothing is told or followed. */
    fun away() {
        place = null
    }

    /** The room refused this member: the player goes on alone. */
    fun alone() {
        place = null
        if (held) player.play(true)
        held = false
    }

    // ---- what the player did ---------------------------------------------------------

    fun playingChanged(playing: Boolean) {
        val now = place ?: return
        if (now.playing == playing) return
        place = Place(playing, player.position, clock())
        tell(if (playing) RoomAction.Play else RoomAction.Pause, player.position)
    }

    fun moved(to: Double) {
        val ours = seekingTo?.let { abs(it - to) < 0.05 } == true
        seekingTo = null
        val now = place ?: return
        if (ours) return
        place = Place(now.playing, to, clock())
        tell(RoomAction.Seek, to)
    }

    private fun follow(commanded: Boolean) {
        val room = place ?: return
        if (fresh || !player.open) return
        val ahead = if (room.playing) (clock() - room.at) / 1000.0 else 0.0
        // The room's clock runs on after the end of the film.
        val end = player.duration?.let { it - 1 }?.takeIf { it > 0 }
        val target = (room.position + ahead).let { if (end == null) it else it.coerceAtMost(end) }
        // A slow connection would otherwise jump again before it recovers.
        val patient = !commanded && correctedAt?.let { clock() - it < CORRECT_EVERY_MS } == true
        if (!patient && Together.outOfStep(player.position, target, commanded)) {
            correctedAt = clock()
            seekingTo = target
            player.seek(target)
        }
        if (player.playing != room.playing) player.play(room.playing)
    }

    private companion object {
        const val CORRECT_EVERY_MS = 20_000L
    }
}
