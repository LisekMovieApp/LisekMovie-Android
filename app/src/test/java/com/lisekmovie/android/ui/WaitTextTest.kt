package com.lisekmovie.android.ui

import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import org.junit.Assert.assertEquals
import org.junit.Test

class WaitTextTest {
    @Test
    fun countdownIsShortAndReadable() {
        assertEquals("45 s", countdownText(45))
        assertEquals("1:00", countdownText(60))
        assertEquals("14:37", countdownText(877))
    }

    @Test
    fun loginErrorNamesTheWaitWhenKnown() {
        assertEquals(
            Message(R.string.error_too_many_attempts_wait, 1_000 + 900_000),
            loginError(ApiException(429, "too_many_attempts", retryAfter = 900), now = 1_000),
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
