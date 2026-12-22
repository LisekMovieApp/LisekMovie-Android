package com.lisekmovie.android.data

import kotlinx.coroutines.runBlocking
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Session renewal against a server that behaves like LisekMovie's API 1. */
class SessionAuthTest {
    private val web = MockWebServer()
    private val kept = mutableMapOf<String, SessionTokens>()
    private val keeper = object : TokenKeeper {
        override fun tokens(serverId: String) = synchronized(kept) { kept[serverId] }
        override fun saveTokens(serverId: String, tokens: SessionTokens) = synchronized(kept) { kept[serverId] = tokens }
        override fun dropRefreshToken(serverId: String) = synchronized(kept) {
            kept[serverId] = kept.getValue(serverId).copy(refresh = null)
        }
    }

    @Volatile private var session: Session? = null

    @Volatile private var goodToken = "new"

    /** Set to answer `/api/auth/refresh` in another way. */
    @Volatile private var refreshAnswer: (() -> MockResponse)? = null
    private val refreshes = CopyOnWriteArrayList<String>()
    private val headers = CopyOnWriteArrayList<String?>()

    @Volatile private var unauthorized = 0
    @Volatile private var now = 0L
    private lateinit var auth: SessionAuth
    private lateinit var signed: OkHttpClient
    private lateinit var api: ApiClient

    @Before
    fun start() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/api/auth/refresh") {
                    refreshes += request.body.readUtf8()
                    return refreshAnswer?.invoke() ?: renewed()
                }
                val header = request.getHeader("Authorization")
                headers += header
                if (request.path == "/api/auth/password") return refusal(401, "invalid_credentials")
                return if (header?.contains("Token=\"$goodToken\"") == true) {
                    MockResponse().setBody("[]")
                } else {
                    refusal(401, "invalid_token")
                }
            }
        }
        web.start()
        val base = web.url("/")
        session = Session(ServerEntry("a", "A", base.toString()), base, "old", "ola")
        kept["a"] = SessionTokens("old", "r1")
        val info = ClientInfo("Test", "JVM", "id", "1")
        val plain = OkHttpClient()
        auth = SessionAuth(plain, { session }, { ApiClient.authorization(info, it) }, keeper, { id, old, new ->
            session = session?.let { if (it.server.id == id && it.token == old) it.copy(token = new) else it }
        }, { now })
        signed = plain.newBuilder().addInterceptor(
            auth,
        ).build()
        api = ApiClient(plain, signed, info, { session }, { unauthorized++ })
    }

    @After
    fun stop() = web.shutdown()

    private fun renewed() = MockResponse().setBody("""{"token":"new","refresh_token":"r2","expires_in":3600,"user":{}}""")

    private fun refusal(status: Int, code: String) =
        MockResponse().setResponseCode(status).setBody("""{"error_code":"$code","message":"x"}""")

    private fun failure(call: suspend () -> Unit): ApiException = try {
        runBlocking { call() }
        throw AssertionError("the call should fail")
    } catch (e: ApiException) {
        e
    }

    @Test
    fun expiredTokenIsRenewedOnceForAllCalls() {
        val errors = CopyOnWriteArrayList<Throwable>()
        List(8) {
            thread { runCatching { runBlocking { api.libraries() } }.onFailure(errors::add) }
        }.forEach { it.join() }
        assertTrue(errors.toString(), errors.isEmpty())
        assertEquals(listOf("""{"refresh_token":"r1"}"""), refreshes)
        assertEquals(SessionTokens("new", "r2"), kept["a"])
        assertEquals("new", session?.token)
        assertEquals(0, unauthorized)
    }

    @Test
    fun refusedRefreshEndsTheSessionAndIsNotRepeated() {
        refreshAnswer = { refusal(401, "refresh_token_reused") }
        assertEquals(401, failure { api.libraries() }.status)
        assertEquals(401, failure { api.libraries() }.status)
        assertEquals(1, refreshes.size)
        assertNull(kept.getValue("a").refresh)
        assertEquals(2, unauthorized)
    }

    @Test
    fun serverTroubleKeepsTheSession() {
        refreshAnswer = { refusal(503, "database_unavailable") }
        assertEquals(503, failure { api.libraries() }.status)
        refreshAnswer = { refusal(429, "too_many_attempts").setHeader("Retry-After", "30") }
        assertEquals(30L, failure { api.libraries() }.retryAfter)
        refreshAnswer = { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        assertEquals("connect", failure { api.libraries() }.code)
        // A refresh token works once: a lost answer is not followed by a second try on its own.
        assertEquals(3, refreshes.size)
        assertEquals(SessionTokens("old", "r1"), kept["a"])
        assertEquals(0, unauthorized)
        refreshAnswer = null
        runBlocking { api.libraries() }
    }

    @Test
    fun endingTokenIsRenewedBeforeTheCall() {
        goodToken = "old"
        auth.expiresIn("old", 3600)
        runBlocking { api.libraries() }
        assertTrue(refreshes.isEmpty())
        // Two minutes to the end are enough; one is not. The server is down: the call goes on.
        now = TimeUnit.SECONDS.toNanos(3480)
        runBlocking { api.libraries() }
        assertTrue(refreshes.isEmpty())
        refreshAnswer = { refusal(503, "database_unavailable") }
        now = TimeUnit.SECONDS.toNanos(3540)
        runBlocking { repeat(3) { api.libraries() } }
        assertEquals(1, refreshes.size)
        // Half a minute later it is tried again, before the call.
        refreshAnswer = null
        goodToken = "new"
        now = TimeUnit.SECONDS.toNanos(3570)
        headers.clear()
        runBlocking { api.libraries() }
        assertEquals(1, headers.size)
        assertEquals("new", session?.token)
    }

    @Test
    fun cancelledCallKeepsTheNewTokens() {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        refreshAnswer = {
            asked.countDown()
            answer.await(10, TimeUnit.SECONDS)
            renewed()
        }
        val done = CountDownLatch(1)
        val call = signed.newCall(Request.Builder().url(web.url("/api/libraries")).build())
        call.enqueue(object : Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) = done.countDown()
            override fun onResponse(call: okhttp3.Call, response: Response) {
                response.close()
                done.countDown()
            }
        })
        assertTrue(asked.await(10, TimeUnit.SECONDS))
        call.cancel()
        answer.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(SessionTokens("new", "r2"), kept["a"])
    }

    @Test
    fun signingOutDuringARenewalStaysSignedOut() {
        refreshAnswer = {
            synchronized(kept) { kept.remove("a") }
            session = null
            renewed()
        }
        assertEquals(401, failure { api.libraries() }.status)
        assertTrue(kept.isEmpty())
        assertNull(session)
    }

    @Test
    fun otherRefusalsAndOldServersDoNotRenew() {
        assertEquals("invalid_credentials", failure { api.changePassword("a", "b") }.code)
        kept["a"] = SessionTokens("old", null)
        assertEquals("invalid_token", failure { api.libraries() }.code)
        assertTrue(refreshes.isEmpty())
    }

    @Test
    fun otherServersNeverGetTheHeader() {
        MockWebServer().use { other ->
            other.enqueue(refusal(401, "invalid_token"))
            other.start()
            signed.newCall(Request.Builder().url(other.url("/picture")).build()).execute().close()
            assertNull(other.takeRequest().getHeader("Authorization"))
        }
        assertTrue(refreshes.isEmpty())
    }
}
