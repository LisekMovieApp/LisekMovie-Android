package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchStateTest {
    @Test
    fun minutesLeftUsesWebRounding() {
        val entry = WatchState(positionSeconds = 1.0, durationSeconds = 150.0)
        assertEquals(2, entry.minutesLeft)
        assertEquals(3, entry.copy(durationSeconds = 151.0).minutesLeft)
        assertEquals(1, entry.copy(durationSeconds = 1.0).minutesLeft)
    }
}
