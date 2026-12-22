package com.lisekmovie.android.ui

import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import org.junit.Assert.assertEquals
import org.junit.Test

class WaitTextTest {
    @Test
    fun wholeMinutesAreRoundedUp() {
        assertEquals("45 s", waitText(45))
        assertEquals("1 min", waitText(60))
        assertEquals("2 min", waitText(61))
        assertEquals("15 min", waitText(900))
    }

    @Test
    fun loginErrorNamesTheWaitWhenKnown() {
        assertEquals(
            Message(R.string.error_too_many_attempts_wait, 900),
            loginError(ApiException(429, "too_many_attempts", retryAfter = 900)),
        )
        assertEquals(Message(R.string.error_too_many_attempts), loginError(ApiException(429, "too_many_attempts")))
        assertEquals(Message(R.string.error_invalid_credentials), loginError(ApiException(401, "invalid_credentials")))
    }

    @Test
    fun missingFileHasItsOwnMessage() {
        assertEquals(R.string.error_file_unavailable, errorMessage(ApiException(404, "media_file_unavailable")))
        assertEquals(R.string.error_generic, errorMessage(ApiException(404, "media_not_found")))
    }
}
