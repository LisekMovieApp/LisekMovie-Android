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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteProtocolTest {
    private val web = MockWebServer()

    @After
    fun stop() = runCatching { web.shutdown() }.let { }

    private fun id(n: Int) = "1a2b3c4d-0000-4000-8000-" + n.toString().padStart(12, '0')

    private fun frame(params: String, n: Int = 1) = """{"type":"remote_command","v":1,"id":"${id(n)}",$params}"""

    private fun read(params: String) = RemoteProtocol.read(frame(params)) as RemoteFrame.Command

    @Test
    fun simpleCommands() {
        assertEquals(RemoteCommand.Pause, read(""""command":"pause"""").command)
        assertEquals(RemoteCommand.Resume, read(""""command":"resume"""").command)
        assertEquals(RemoteCommand.Reload, read(""""command":"reload"""").command)
        assertEquals(RemoteCommand.Stop(null), read(""""command":"stop"""").command)
        val home = read(""""command":"goto_home","note":"Przerwa\u0007"""").command as RemoteCommand.GotoHome
        assertEquals(RemoteNotice(title = "", text = "Przerwa", seconds = 8), home.note)
    }

    @Test
    fun parametersAreChecked() {
        assertEquals(RemoteCommand.Seek(-30), read(""""command":"seek","seconds":-30""").command)
        assertEquals("as the server writes it", RemoteCommand.Seek(20), read(""""command":"seek","seconds":20.0""").command)
        for (bad in listOf("0", "3601", "-3601", "0.2", "1e300", "\"10\"", "null", "[]")) {
            assertEquals(bad, RemoteOutcome.BadParameters, read(""""command":"seek","seconds":$bad""").refused)
        }
        assertEquals(RemoteOutcome.BadParameters, read(""""command":"message","text":" \n"""").refused)
    }

    @Test
    fun messagesArePlainAndBounded() {
        val long = read(
            """"command":"message","title":"${"t\\u202e".repeat(200)}","text":"${"ż".repeat(900)}",""" +
                """"level":"warning","duration_seconds":9999,"pause_video":true""",
        ).command as RemoteCommand.Message
        assertEquals(RemoteNotice("t".repeat(80), "ż".repeat(500), warning = true, seconds = 300, pauseVideo = true), long.notice)
        val short = read(""""command":"message","text":"<b>a</b>\nb"""").command as RemoteCommand.Message
        assertEquals(RemoteNotice("", "<b>a</b>\nb", seconds = 10), short.notice)
    }

    @Test
    fun unknownThings() {
        assertEquals(RemoteOutcome.Unsupported, read(""""command":"dance"""").refused)
        assertEquals(
            RemoteOutcome.Unsupported,
            (RemoteProtocol.read("""{"type":"remote_command","v":2,"id":"${id(1)}","command":"pause"}""") as RemoteFrame.Command).refused,
        )
        for (text in listOf("", "[]", "{}", """{"type":"library_changed"}""", """{"type":"remote_command","v":1,"id":"x","command":"pause"}""")) {
            assertEquals(text, RemoteFrame.Other, RemoteProtocol.read(text))
        }
    }

    @Test
    fun answersRepeatsAndWaits() {
        assertEquals("""{"type":"remote_ack","id":"a","ok":true,"state":"paused"}""", RemoteProtocol.ack("a", RemoteOutcome.Paused))
        assertEquals(
            """{"type":"remote_ack","id":"a","ok":false,"state":"idle","error":"nothing_playing"}""",
            RemoteProtocol.ack("a", RemoteOutcome.NothingPlaying),
        )
        val seen = SeenCommands(kept = 2)
        assertTrue(seen.add("a"))
        assertFalse(seen.add("a"))
        assertTrue(seen.add("b") && seen.add("c") && seen.add("a"))
        val backoff = Backoff()
        assertEquals(listOf(2L, 4L, 8L, 16L, 32L, 60L, 60L), List(7) { backoff.next() / 1000 })
        backoff.reset()
        assertEquals(2000L, backoff.next())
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

    private fun remote(checkSession: suspend () -> Unit = {}, features: List<String> = listOf(RemoteProtocol.FEATURE)): RemoteSocket {
        val base = web.url("/lisek")
        val session = Session(ServerEntry("1", "Dom", base.toString()), base, "secret", "ola")
        return RemoteSocket(
            http = OkHttpClient(),
            session = { session },
            hello = { ClientHello(product = "lisek-server", features = features) },
            checkSession = checkSession,
            app = "androidtv",
            wait = {},
        )
    }

    @Test
    fun commandsAreCarriedOutAndAnswered() = runBlocking {
        val peer = Peer()
        web.enqueue(MockResponse().withWebSocketUpgrade(peer))
        val done = mutableListOf<RemoteCommand>()
        val listening = launch {
            remote().listen {
                done += it
                RemoteOutcome.Paused
            }
        }
        withTimeout(10_000) {
            val server = peer.opened.receive()
            assertEquals(RemoteProtocol.login("secret", "androidtv"), peer.frames.receive())
            server.send("""{"type":"ready"}""")
            server.send(frame(""""command":"pause"""", 1))
            assertEquals(RemoteProtocol.ack(id(1), RemoteOutcome.Paused), peer.frames.receive())
            // The same id again is not carried out; an unknown command is refused.
            server.send(frame(""""command":"pause"""", 1))
            server.send(frame(""""command":"dance"""", 2))
            assertEquals(RemoteProtocol.ack(id(2), RemoteOutcome.Unsupported), peer.frames.receive())
        }
        listening.cancel()
        assertEquals(listOf<RemoteCommand>(RemoteCommand.Pause), done)
        val request = web.takeRequest()
        assertEquals("/lisek/api/notifications/socket", request.path)
        assertNull("the token goes in the first frame", request.getHeader("Authorization"))
    }

    @Test
    fun aLostConnectionIsOpenedAgainAndAnEndedSessionIsNot() = runBlocking {
        val first = Peer()
        val second = Peer()
        web.enqueue(MockResponse().withWebSocketUpgrade(first))
        web.enqueue(MockResponse().withWebSocketUpgrade(second))
        var checks = 0
        val listening = launch {
            // The third check comes after `signed_out`: the server has ended the session.
            remote(checkSession = { if (++checks == 3) throw ApiException(401, "invalid_token") }).listen { RemoteOutcome.Failed }
        }
        withTimeout(10_000) {
            first.opened.receive().close(1001, null)
            second.opened.receive().send("""{"type":"signed_out"}""")
            listening.join()
        }
        assertEquals(3, checks)
    }

    @Test
    fun olderServersAreLeftAlone() = runBlocking {
        withTimeout(10_000) { remote(features = listOf("password_login")).listen { RemoteOutcome.Failed } }
        assertEquals(0, web.requestCount)
    }
}
