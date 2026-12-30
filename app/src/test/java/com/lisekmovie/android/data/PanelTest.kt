package com.lisekmovie.android.data

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelTest {
    private val web = MockWebServer()
    private var unauthorized = 0

    private fun api(): ApiClient {
        val base = web.url("/")
        val http = OkHttpClient()
        val info = ClientInfo("LisekMovie Android", "Pixel", "telefon-1", "0.6.0")
        // The app's own client adds the session's token (SessionAuth).
        val signed = http.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", ApiClient.authorization(info, "own")).build())
        }.build()
        val session = Session(ServerEntry(id = "s", name = "Dom", url = base.toString()), base, "own", "lemon")
        return ApiClient(http, signed, info, { session }, { unauthorized++ })
    }

    @After
    fun stop() = web.shutdown()

    @Test
    fun aTicketIsAPageOfTheServer() = runBlocking {
        web.enqueue(MockResponse().setBody("""{"path":"/open-panel?app=1#abc-DEF_1","expires_in":60}"""))
        val ticket = api().panelTicket(inApp = true)
        val request = web.takeRequest()
        assertEquals("/api/admin/panel-ticket", request.path)
        assertEquals("""{"in_app":true}""", request.body.readUtf8())
        val page = ApiClient.join("https://dom.example/lisek".toHttpUrl(), ticket.path)
        assertEquals("https://dom.example/lisek/open-panel?app=1#abc-DEF_1", page.toString())
        assertFalse("not in a log", ticket.toString().contains("abc"))
    }

    @Test
    fun anOlderServerHasNoTickets() = runBlocking {
        web.enqueue(MockResponse().setResponseCode(404).setBody("""{"error_code":"not_found"}"""))
        val refused = runCatching { api().panelTicket(inApp = false) }.exceptionOrNull() as ApiException
        assertEquals(404, refused.status)
        assertEquals(0, unauthorized)
    }

    @Test
    fun closingThePanelEndsItsSessionAndNotTheApps() = runBlocking {
        web.enqueue(MockResponse().setBody("""{"ok":true}"""))
        api().endPanelSession(web.url("/"), "panels")
        val request = web.takeRequest()
        assertEquals("/api/auth/logout", request.path)
        assertTrue(request.getHeader("Authorization").orEmpty().contains("Token=\"panels\""))
    }

    @Test
    fun onlyTheServerItselfOpensInThePanel() {
        val site = PanelSite("http://192.168.1.10:8096/".toHttpUrl())
        assertEquals("http://192.168.1.10:8096/admin", site.signInPage.toString())
        assertTrue(site.owns("http://192.168.1.10:8096/admin/users?x=1"))
        for (other in listOf("https://192.168.1.10:8096/", "http://192.168.1.10/", "http://192.168.1.10:8096.evil.example/", "http://192.168.1.10:8096@evil.example/", "javascript:alert(1)", "intent://x")) {
            assertFalse(other, site.owns(other))
        }
    }

    @Test
    fun theSessionIsFoundAmongTheCookies() {
        assertEquals("abc-DEF_1", PanelSite.sessionIn("lisek_signed_in=1; lisek_session=abc-DEF_1; x=y"))
        for (none in listOf(null, "", "lisek_signed_in=1", "lisek_session=", "my_lisek_session=abc", "lisek_session=a\"b")) {
            assertNull(PanelSite.sessionIn(none))
        }
    }
}
