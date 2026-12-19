package com.lisekmovie.android.ui.servers

import com.lisekmovie.android.data.ApiClient
import com.lisekmovie.android.data.DeviceCodeStart
import com.lisekmovie.android.data.DeviceCodeStartRequest
import com.lisekmovie.android.data.DeviceCodeTokenRequest
import com.lisekmovie.android.ui.components.qrMatrix
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeLoginTest {
    @Test
    fun linkUsesTheSavedAddress() {
        val base = "http://192.168.1.20:8096/".toHttpUrl()
        assertEquals("http://192.168.1.20:8096/link", codeLink(base, null))
        assertEquals("http://192.168.1.20:8096/link?code=ACDE-FGHJ", codeLink(base, "ACDE-FGHJ"))
        assertEquals("https://nas.example.com/lisek/link?code=AB", codeLink("https://nas.example.com/lisek/".toHttpUrl(), "AB"))
    }

    @Test
    fun requestsCarryEveryField() {
        // The encoder leaves default values out: refresh must reach the server as false.
        val token = ApiClient.json.encodeToString(DeviceCodeTokenRequest.serializer(), DeviceCodeTokenRequest("secret", refresh = false))
        assertTrue(token, "\"refresh\":false" in token)
        val start = ApiClient.json.encodeToString(
            DeviceCodeStartRequest.serializer(),
            DeviceCodeStartRequest("LisekMovie Android", "Pixel", "id", "0.4.3", platform = "android"),
        )
        assertTrue(start, "\"platform\":\"android\"" in start && "\"device_id\":\"id\"" in start)
    }

    @Test
    fun startAnswerDecodes() {
        val start = ApiClient.json.decodeFromString(
            DeviceCodeStart.serializer(),
            """{"device_code":"secret-dc","user_code":"ACDE-FGHJ","verification_uri":"http://h/link","verification_uri_complete":"http://h/link?code=ACDE-FGHJ","expires_in":600,"interval":5}""",
        )
        assertEquals("ACDE-FGHJ", start.userCode)
        assertEquals(5L, start.interval)
        // The secret never shows in logs.
        assertTrue("secret-dc" !in start.toString())
    }

    @Test
    fun qrFitsALink() {
        val matrix = qrMatrix("http://192.168.1.20:8096/link?code=ACDE-FGHJ")
        assertNotNull(matrix)
        assertTrue(matrix!!.width >= 21)
    }
}
