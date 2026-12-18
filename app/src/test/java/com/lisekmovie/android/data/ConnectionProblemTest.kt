package com.lisekmovie.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ConnectionProblemTest {
    @Test fun tellsWhereToLook() {
        assertEquals(ConnectionProblem.NoNetwork, ConnectionProblem.of(SocketTimeoutException(), online = false))
        assertEquals(ConnectionProblem.NameNotFound, ConnectionProblem.of(UnknownHostException("lisek.example"), online = true))
        assertEquals(
            ConnectionProblem.Refused,
            ConnectionProblem.of(ConnectException("Failed to connect to /192.168.1.20:8096: ECONNREFUSED (Connection refused)"), online = true),
        )
        assertEquals(ConnectionProblem.NoAnswer, ConnectionProblem.of(SocketTimeoutException("timeout"), online = true))
        assertEquals(
            ConnectionProblem.NoNetwork,
            ConnectionProblem.of(IOException("connect failed: ENETUNREACH (Network is unreachable)"), online = true),
        )
    }

    @Test fun onlyPassingProblemsAreRetried() {
        assertTrue(ApiException(0, "connect").isTemporary())
        assertTrue(ApiException(503, "transcode_capacity_reached").isTemporary())
        assertTrue(ApiException(502, null).isTemporary())
        assertFalse(ApiException(404, "not_found").isTemporary())
        assertFalse(ApiException(401, "invalid_credentials").isTemporary())
    }
}
