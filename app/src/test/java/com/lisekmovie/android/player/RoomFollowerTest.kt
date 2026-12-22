package com.lisekmovie.android.player

import com.lisekmovie.android.data.RoomAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomFollowerTest {
    private var now = 0L
    private val told = mutableListOf<Pair<RoomAction, Double>>()

    /** Calls the follower back like the real player's listener. */
    private inner class Screen : FollowingPlayer {
        override var open = true
        override var playing = false
        override var position = 0.0
        override var duration: Double? = 100.0
        val seeks = mutableListOf<Double>()

        override fun seek(to: Double) {
            seeks += to
            position = to
            room.moved(to)
        }

        override fun play(on: Boolean) {
            if (playing == on) return
            playing = on
            room.playingChanged(on)
        }
    }

    private val screen = Screen()
    private val room: RoomFollower = RoomFollower(screen, { action, at -> told += action to at }, { now })

    @Test
    fun waitsForTheRoomAndGoesWhereItIs() {
        assertFalse(room.opening())
        room.be(playing = true, position = 20.0, commanded = true)
        assertTrue("not before the stream is ready", screen.seeks.isEmpty())
        now += 3000
        room.ready()
        assertEquals(listOf(23.0), screen.seeks)
        assertTrue(screen.playing)
        assertTrue("following is not told back", told.isEmpty())
        // A new stream (another quality) opens as the room is.
        assertTrue(room.opening())
    }

    @Test
    fun tellsWhatTheUserDoes() {
        room.opening()
        room.be(playing = false, position = 0.0, commanded = true)
        room.ready()
        screen.play(true)
        screen.seek(40.0)
        screen.play(false)
        assertEquals(listOf(RoomAction.Play to 0.0, RoomAction.Seek to 40.0, RoomAction.Pause to 40.0), told)
        told.clear()
        // What the room repeats changes nothing.
        room.be(playing = false, position = 40.0, commanded = false)
        assertTrue(told.isEmpty())
        assertEquals(listOf(40.0), screen.seeks)
    }

    @Test
    fun othersMoveThePlayer() {
        room.opening()
        room.be(playing = false, position = 0.0, commanded = true)
        room.ready()
        room.did(RoomAction.Seek, 30.0)
        assertEquals(30.0, screen.position, 0.0)
        assertFalse(screen.playing)
        room.did(RoomAction.Play, 30.0)
        assertTrue(screen.playing)
        // Past the end the room's clock runs on; the player stays before it.
        room.did(RoomAction.Seek, 500.0)
        assertEquals(99.0, screen.position, 0.0)
        assertTrue(told.isEmpty())
    }

    @Test
    fun smallDriftIsLeftAndCorrectionsAreRare() {
        room.opening()
        room.be(playing = true, position = 10.0, commanded = true)
        room.ready()
        screen.seeks.clear()
        now += 60_000
        screen.position = 12.0
        room.be(playing = true, position = 10.0, commanded = false)
        assertTrue(screen.seeks.isEmpty())
        screen.position = 5.0
        room.be(playing = true, position = 10.0, commanded = false)
        screen.position = 5.0
        now += 10_000
        room.be(playing = true, position = 20.0, commanded = false)
        assertEquals("once in 20 seconds", listOf(10.0), screen.seeks)
    }

    @Test
    fun goesOnAloneWhenRefused() {
        room.opening()
        room.alone()
        assertTrue(screen.playing)
        screen.play(false)
        assertTrue(told.isEmpty())
    }

    @Test
    fun leavingTheAppDoesNotPauseTheOthers() {
        room.opening()
        room.be(playing = true, position = 10.0, commanded = true)
        room.ready()
        room.away()
        screen.play(false)
        assertTrue(told.isEmpty())
        room.be(playing = true, position = 60.0, commanded = true)
        assertEquals(60.0, screen.position, 0.0)
        assertTrue(screen.playing)
    }
}
