package com.lisekmovie.android.data

import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadsTest {
    @Test
    fun extensionOfTheOriginalFile() {
        assertEquals("mkv", DownloadStore.extension("Film (2020).MKV"))
        assertEquals("mp4", DownloadStore.extension("Serial_S01E02.mp4"))
        assertEquals("bin", DownloadStore.extension("no-extension"))
        assertEquals("bin", DownloadStore.extension("odd./../"))
    }

    @Test
    fun sizesLikeTheWebPanel() {
        assertEquals("700 B", DownloadStore.formatSize(700))
        assertEquals("1.5 KB", DownloadStore.formatSize(1536))
        assertEquals("700 MB", DownloadStore.formatSize(700L * 1024 * 1024))
        assertEquals("1.4 GB", DownloadStore.formatSize((1.4 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun progressAndEpisodeCode() {
        val d = Download(itemId = "a", serverId = "s", title = "T", season = 1, episode = 2, sizeBytes = 200, downloadedBytes = 50)
        assertEquals(0.25f, d.fraction)
        assertEquals("S1E2", d.episodeCode)
        assertNull(d.copy(season = null, episode = null).episodeCode)
        assertNull(d.watchProgress)
        assertEquals(0.5f, d.copy(durationSeconds = 100.0, positionSeconds = 50.0).watchProgress)
        assertNull(d.copy(durationSeconds = 100.0, positionSeconds = 50.0, watched = true).watchProgress)
    }

    @Test
    fun listSurvivesARoundTrip() {
        val list = listOf(
            Download(itemId = "a", serverId = "s", title = "Film", status = DownloadStatus.Done, pendingSync = true, positionSeconds = 12.5),
            Download(itemId = "b", serverId = "s", title = "Ep", seriesTitle = "Show", season = 2, episode = 3,
                subtitles = listOf(OfflineSubtitle("sub_0.vtt", "pl", "Polski", isDefault = true))),
        )
        val serializer = ListSerializer(Download.serializer())
        val text = ApiClient.json.encodeToString(serializer, list)
        assertEquals(list, ApiClient.json.decodeFromString(serializer, text))
        // Unknown statuses from a newer version do not break the list.
        val newer = text.replace("\"done\"", "\"paused\"")
        assertEquals(DownloadStatus.Queued, ApiClient.json.decodeFromString(serializer, newer)[0].status)
    }
}
