package com.lisekmovie.android.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test

class PlaybackRecoveryTest {
    @Test fun decoderErrorsDoNotReopenTheSameStream() {
        assertTrue(isPermanentDecoderFailure(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertTrue(isPermanentDecoderFailure(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertFalse(isPermanentDecoderFailure(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED))
        assertFalse(isPermanentDecoderFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
    }

    @Test fun truncatedPlaylistDoesNotCountAsCompleted() {
        assertTrue(endedEarly(90_000, 3600.0, 90_000))
        assertFalse(endedEarly(3_595_000, 3600.0, 3_600_000))
    }

    @Test fun unknownDurationFallsBackToPlayerDuration() {
        assertTrue(endedEarly(20_000, null, 120_000))
        assertFalse(endedEarly(20_000, Double.NaN, -1))
        assertFalse(endedEarly(20_000, 0.0, null))
    }
}
