package com.lisekmovie.android.data

import com.lisekmovie.android.ui.home.heroItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class StageOneTest {
    @Test fun oneLoadPerRestartEvenWhenNavigatingBack() {
        val gate = com.lisekmovie.android.ui.ResumeRefresh(3)
        assertFalse(gate.shouldRefresh(3))
        assertTrue(gate.shouldRefresh(4))
        assertFalse(gate.shouldRefresh(4))
        assertFalse(gate.shouldRefresh(0))
        assertTrue(gate.shouldRefresh(1))
    }

    @Test fun cancellingReadStopsTheActualCall() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            throw IOException("test stopped")
        }.build()
        val call = client.newCall(Request.Builder().url("https://example.invalid/").build())
        val job = launch(Dispatchers.IO) { call.readApi { it.code } }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            job.cancel()
            assertTrue(call.isCanceled())
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun heroStopsAfterFiveDistinctTitles() {
        val unused = object : AbstractList<MediaItem>() {
            override val size = 1
            override fun get(index: Int): MediaItem = error("Read past the last slide")
        }
        val feed = HomeFeed(hero = MediaItem("A"), recommended = listOf(
            MediaItem("A"), MediaItem("X", itemType = "collection"), MediaItem("B"),
            MediaItem("C"), MediaItem("D"), MediaItem("E")), popular = unused)
        assertEquals(listOf("A", "B", "C", "D", "E"), heroItems(feed).map { it.id })
    }
}
