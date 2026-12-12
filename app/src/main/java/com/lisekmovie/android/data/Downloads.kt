package com.lisekmovie.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** Where one download is. */
@Serializable
enum class DownloadStatus {
    /** Waiting for its turn (or for its server's session). */
    @SerialName("queued") Queued,
    @SerialName("running") Running,
    /** Stopped by a lost connection; goes on by itself when the network is back. */
    @SerialName("waiting") Waiting,
    /** The server refused it (no permission, file gone). */
    @SerialName("failed") Failed,
    @SerialName("done") Done,
}

/** An external subtitle saved next to the video (WebVTT). */
@Serializable
data class OfflineSubtitle(
    val file: String,
    val language: String? = null,
    val label: String? = null,
    val forced: Boolean = false,
    @SerialName("is_default") val isDefault: Boolean = false,
)

/**
 * One film or episode saved on this phone (the server's original file,
 * `POST /api/media/{id}/download-ticket`), with the viewer's position on it.
 */
@Serializable
data class Download(
    @SerialName("item_id") val itemId: String,
    /** [ServerEntry.id] of the server it came from: progress goes back only there. */
    @SerialName("server_id") val serverId: String,
    val title: String,
    @SerialName("series_title") val seriesTitle: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** Server path of the poster saved with it (`poster_url`), fetched once. */
    @SerialName("image_path") val imagePath: String = "",
    @SerialName("file_name") val fileName: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    @SerialName("downloaded_bytes") val downloadedBytes: Long = 0,
    val status: DownloadStatus = DownloadStatus.Queued,
    /** Server error code of a failed download. */
    val error: String? = null,
    @SerialName("position_seconds") val positionSeconds: Double = 0.0,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val watched: Boolean = false,
    /** Watched offline: the position still has to go to the server. */
    @SerialName("pending_sync") val pendingSync: Boolean = false,
    val subtitles: List<OfflineSubtitle> = emptyList(),
    @SerialName("added_at") val addedAt: Long = 0,
) {
    val isEpisode: Boolean get() = season != null || episode != null

    /** "S1E2" of an episode, or null. */
    val episodeCode: String?
        get() = if (!isEpisode) null else "S${season ?: 0}E${episode ?: 0}"

    val fraction: Float
        get() = if (sizeBytes > 0) (downloadedBytes.toFloat() / sizeBytes).coerceIn(0f, 1f) else 0f

    /** Watched share, or null when not started or finished. */
    val watchProgress: Float?
        get() {
            val d = durationSeconds ?: return null
            if (watched || positionSeconds <= 0 || d <= 0) return null
            return (positionSeconds / d).toFloat().coerceIn(0f, 1f)
        }
}

/**
 * The downloads of this device: a JSON list in the app's files and the videos in
 * the app's own external folder (no storage permission; removed with the app).
 */
class DownloadStore(private val context: Context) {
    private val listFile = File(context.filesDir, "downloads.json")
    private val state = MutableStateFlow(read())
    private val lock = Any()

    val all: StateFlow<List<Download>> get() = state

    fun get(itemId: String, serverId: String): Download? =
        state.value.firstOrNull { it.itemId == itemId && it.serverId == serverId }

    /** Adds [download], or does nothing when the item is already there. */
    fun add(download: Download): Boolean = synchronized(lock) {
        if (get(download.itemId, download.serverId) != null) return false
        save(state.value + download)
        true
    }

    /** Changes one download; null when it was removed meanwhile. */
    fun update(itemId: String, serverId: String, change: (Download) -> Download): Download? = synchronized(lock) {
        var changed: Download? = null
        val list = state.value.map {
            if (it.itemId == itemId && it.serverId == serverId) change(it).also { c -> changed = c } else it
        }
        if (changed != null) save(list)
        changed
    }

    /** Forgets a download and deletes its files. */
    fun remove(itemId: String, serverId: String) {
        synchronized(lock) { save(state.value.filterNot { it.itemId == itemId && it.serverId == serverId }) }
        folder(serverId, itemId).deleteRecursively()
    }

    /** Every download of a removed server. */
    fun removeServer(serverId: String) {
        synchronized(lock) { save(state.value.filterNot { it.serverId == serverId }) }
        File(root(), safe(serverId)).deleteRecursively()
    }

    /** Folder of one download: the video, its subtitles and poster. */
    fun folder(serverId: String, itemId: String): File = File(File(root(), safe(serverId)), safe(itemId))

    fun video(d: Download): File = File(folder(d.serverId, d.itemId), VIDEO_PREFIX + extension(d.fileName))

    fun poster(d: Download): File = File(folder(d.serverId, d.itemId), "poster.jpg")

    fun subtitle(d: Download, name: String): File = File(folder(d.serverId, d.itemId), name)

    /** Bytes used by all downloads. */
    fun usedBytes(): Long = root().walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** Free space where the downloads go. */
    fun freeBytes(): Long = root().usableSpace

    private fun root(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "downloads").apply { mkdirs() }
    }

    private fun save(list: List<Download>) {
        state.value = list
        val tmp = File(listFile.path + ".tmp")
        tmp.writeText(ApiClient.json.encodeToString(ListSerializer(Download.serializer()), list))
        if (!tmp.renameTo(listFile)) {
            listFile.delete()
            tmp.renameTo(listFile)
        }
    }

    private fun read(): List<Download> {
        val list = runCatching {
            ApiClient.json.decodeFromString(ListSerializer(Download.serializer()), listFile.readText())
        }.getOrDefault(emptyList())
        // A download that was running when the app stopped goes on from where its file ends.
        return list.map { if (it.status == DownloadStatus.Running) it.copy(status = DownloadStatus.Queued) else it }
    }

    companion object {
        private const val VIDEO_PREFIX = "video."

        /** The original file's extension (`mkv`, `mp4`), or `bin`. */
        fun extension(fileName: String): String =
            fileName.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(8).ifEmpty { "bin" }

        private fun safe(value: String): String = value.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "_" }

        /** "1.4 GB", "700 MB" (as the web panel shows download sizes). */
        fun formatSize(bytes: Long): String {
            val units = listOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var unit = 0
            while (value >= 1024 && unit < units.size - 1) {
                value /= 1024
                unit++
            }
            val number = if (value >= 10 || unit == 0) Math.round(value).toString() else String.format(java.util.Locale.US, "%.1f", value)
            return "$number ${units[unit]}"
        }
    }
}
