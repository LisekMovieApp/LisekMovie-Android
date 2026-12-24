package com.lisekmovie.android.data

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class TogetherTest {
    private val web = MockWebServer()

    @Before
    fun start() = web.start()

    @After
    fun stop() = web.shutdown()

    @Test
    fun codesAsPeopleTypeThem() {
        for (typed in listOf("ABC234", " abc 234 ", "abc-234", "http://192.168.1.20:8096/together/ABC234", "https://kino.example/together/abc234/?x=1")) {
            assertEquals(typed, "ABC234", Together.normalizeCode(typed))
        }
        for (wrong in listOf("", "ABC23", "ABC2345", "ABC10I", "ąbc234", "ßbc234", "http://x/watch/ABC234")) {
            assertNull(wrong, Together.normalizeCode(wrong))
        }
    }

    @Test
    fun framesAreChecked() {
        assertEquals(
            RoomEvent.Did(RoomAction.Seek, 12.5, "Ola"),
            Together.read("""{"type":"command","action":"seek","position":12.5,"by":"Ola\u0007"}"""),
        )
        assertEquals(RoomEvent.State(true, 3.0), Together.read("""{"type":"state","playing":true,"position":3}"""))
        assertEquals(RoomEvent.Members(listOf("Ola")), Together.read("""{"type":"members","members":[{"user_id":"1","username":"Ola"}]}"""))
        assertEquals(RoomEvent.Refused(RoomRefusal.Full), Together.read("""{"type":"error","code":"room_full"}"""))
        for (unknown in listOf(
            """{"type":"chat","text":"x"}""",
            """{"type":"command","action":"dance","position":1}""",
            """{"type":"state","playing":true,"position":-1}""",
            """{"type":"state","playing":"true","position":1}""",
            "hello",
        )) {
            assertNull(unknown, Together.read(unknown))
        }
    }

    /** The server's side of a socket. */
    private class Peer : WebSocketListener() {
        val opened = Channel<WebSocket>(1)
        val frames = Channel<String>(16)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.trySend(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            frames.trySend(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }

    private fun socket(checkSession: suspend () -> Unit = {}): RoomSocket {
        val base = web.url("/lisek")
        val session = Session(ServerEntry("1", "Dom", base.toString()), base, "secret", "ola")
        return RoomSocket(OkHttpClient(), { session }, checkSession, "ABC234", wait = {})
    }

    private val joined = """{"type":"joined","code":"ABC234","item_id":"i","title":"Film","members":[{"username":"ola"}],"playing":true,"position":7.5}"""

    @Test
    fun staysInTheRoomOverALostConnection() = runBlocking {
        val first = Peer()
        val second = Peer()
        web.enqueue(MockResponse().withWebSocketUpgrade(first))
        web.enqueue(MockResponse().withWebSocketUpgrade(second))
        val heard = Channel<RoomEvent>(16)
        val socket = socket()
        val staying = launch { socket.stay { heard.send(it) } }
        withTimeout(10_000) {
            val server = first.opened.receive()
            assertEquals("""{"token":"secret","code":"ABC234"}""", first.frames.receive())
            socket.did(RoomAction.Pause, 1.0) // Not in the room yet: told to nobody.
            server.send(joined)
            assertEquals(7.5, (heard.receive() as RoomEvent.Joined).room.position, 0.0)
            socket.did(RoomAction.Play, 7.5)
            assertEquals("""{"type":"play","position":7.5}""", first.frames.receive())
            server.close(1001, null)
            assertEquals(RoomEvent.Lost, heard.receive())
            val again = second.opened.receive()
            second.frames.receive()
            again.send(joined)
            assertEquals("ABC234", (heard.receive() as RoomEvent.Joined).room.code)
            again.send("""{"type":"error","code":"room_not_found"}""")
            assertEquals(RoomEvent.Refused(RoomRefusal.NotFound), heard.receive())
            staying.join()
        }
        assertEquals("/lisek/api/syncplay/socket", web.takeRequest().path)
    }

    @Test
    fun aTokenRenewedMeanwhileIsTriedOnce() = runBlocking {
        repeat(2) {
            web.enqueue(
                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        webSocket.send("""{"type":"error","code":"unauthorized"}""")
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }
                }),
            )
        }
        val heard = mutableListOf<RoomEvent>()
        withTimeout(10_000) { socket().stay { heard += it } }
        assertEquals(listOf<RoomEvent>(RoomEvent.Refused(RoomRefusal.SignedOut)), heard)
        assertEquals(2, web.requestCount)
    }
}
