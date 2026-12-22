package com.lisekmovie.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** `GET /api/media/{id}/file-status` (server feature [FEATURE]). */
@Serializable
data class FileStatus(
    /** `missing`, or null when the file is fine. */
    val state: String? = null,
    @SerialName("missing_since") val missingSince: String? = null,
    /** Set for some days after the file was replaced (ISO 8601). */
    @SerialName("reuploaded_at") val reuploadedAt: String? = null,
    @SerialName("reupload_change") val change: ReuploadChange? = null,
) {
    /** The file is not on the server's disk: it cannot be played. */
    val isMissing: Boolean get() = state == "missing"

    companion object {
        /** Feature flag of the file status endpoints. */
        const val FEATURE = "file_status"
    }
}

/** What the replaced file was like, and what the new one is like. */
@Serializable
data class ReuploadChange(val before: FileFacts? = null, val after: FileFacts? = null) {
    /**
     * The facts known on both sides that differ. Lengths within a second of each other
     * count as equal.
     */
    val differences: List<FileDifference>
        get() {
            val b = before ?: return emptyList()
            val a = after ?: return emptyList()
            return buildList {
                pair(b.height, a.height)?.let { add(FileDifference.Height(it.first, it.second)) }
                pair(b.size, a.size)?.let { add(FileDifference.Size(it.first, it.second)) }
                val (codecBefore, codecAfter) = b.videoCodec.orEmpty() to a.videoCodec.orEmpty()
                if (codecBefore.isNotEmpty() && codecAfter.isNotEmpty() && !codecBefore.equals(codecAfter, ignoreCase = true)) {
                    add(FileDifference.Codec(codecBefore, codecAfter))
                }
                val (lengthBefore, lengthAfter) = (b.duration ?: 0.0) to (a.duration ?: 0.0)
                if (lengthBefore > 0 && lengthAfter > 0 && abs(lengthBefore - lengthAfter) >= 1) {
                    add(FileDifference.Duration(lengthBefore, lengthAfter))
                }
            }
        }

    private fun pair(before: Long?, after: Long?): Pair<Long, Long>? =
        if (before != null && after != null && before > 0 && after > 0 && before != after) before to after else null
}

/** Facts about a video file; each may be unknown. */
@Serializable
data class FileFacts(
    val height: Long? = null,
    /** Bytes. */
    val size: Long? = null,
    @SerialName("video_codec") val videoCodec: String? = null,
    /** Seconds. */
    val duration: Double? = null,
)

/** A fact that differs between the old and the new file. */
sealed interface FileDifference {
    data class Height(val before: Long, val after: Long) : FileDifference
    data class Size(val before: Long, val after: Long) : FileDifference
    data class Codec(val before: String, val after: String) : FileDifference
    data class Duration(val before: Double, val after: Double) : FileDifference
}

/** `GET /api/media/file-flags`: the marks of the whole library at once. */
@Serializable
data class FileFlags(
    val reuploaded: List<ReuploadedItem> = emptyList(),
    val missing: List<String> = emptyList(),
)

@Serializable
data class ReuploadedItem(
    val id: String = "",
    /** The series card an episode shows under. */
    @SerialName("series_item_id") val seriesItemId: String? = null,
)

/** The mark a card shows. */
enum class FileMark { Missing, Reuploaded }

/** [FileFlags] ready to look items up in. */
class FileMarks(flags: FileFlags = FileFlags()) {
    private val missing = flags.missing.toSet()

    // A series card stands for its episodes.
    private val reuploaded = flags.reuploaded.flatMapTo(HashSet()) { listOfNotNull(it.id, it.seriesItemId) }

    /** The mark of an item; a missing file wins over a replaced one. */
    fun of(id: String?): FileMark? = when (id) {
        null -> null
        in missing -> FileMark.Missing
        in reuploaded -> FileMark.Reuploaded
        else -> null
    }
}
