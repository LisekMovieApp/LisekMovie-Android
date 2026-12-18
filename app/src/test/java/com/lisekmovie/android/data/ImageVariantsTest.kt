package com.lisekmovie.android.data

import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageVariantsTest {
    private val base = "https://example.test/lisek/".toHttpUrl()
    private val path = "${base}api/media/abc/"
    private val hello = Json.decodeFromString<ClientHello>(
        """{"product":"lisek-server","features":["image_variants"],"image_variants":[780,342,500,1280]}""",
    )

    @Test fun picksSmallestCopyThatCoversTheView() {
        assertEquals("${path}poster?w=342", hello.variantFor(base, path + "poster", 300, 450))
        assertEquals("${path}poster?w=500", hello.variantFor(base, path + "poster", 300, 600))
        assertEquals("${path}backdrop?w=780", hello.variantFor(base, path + "backdrop", 510, 300))
        assertEquals("${path}thumb?w=1280", hello.variantFor(base, path + "thumb", 1280, 720))
    }

    @Test fun leavesFullSizeAndUnrelatedRequestsAlone() {
        assertNull(hello.variantFor(base, path + "backdrop", 1080, 1800))
        assertNull(hello.variantFor(base, path + "poster", 0, 200))
        for (suffix in listOf("poster?w=100", "poster?ticket=x", "stream", "logo", "other/thumb")) {
            assertNull(hello.variantFor(base, path + suffix, 100, 100))
        }
        assertNull(hello.variantFor(base, "https://other.test/api/media/a/poster", 100, 100))
        assertNull(hello.copy(features = emptyList()).variantFor(base, path + "poster", 100, 100))
        assertNull(ClientHello().variantFor(base, path + "poster", 100, 100))
    }
}
