package com.lisekmovie.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Audiobooks (desktop crates/lisek-core/src/books.rs): `/api/audiobooks/*`.
// Positions are in book time: a file's `offset_seconds` plus the time in that file.

/** A book of an audiobook library (`AudiobookRow`). */
@Serializable
data class Audiobook(
    val id: String = "",
    @SerialName("library_id") val libraryId: String = "",
    val title: String = "",
    val author: String? = null,
    val narrator: String? = null,
    val series: String? = null,
    @SerialName("series_index") val seriesIndex: Double? = null,
    val year: Int? = null,
    val genre: String? = null,
    val description: String? = null,
    val publisher: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    @SerialName("file_count") val fileCount: Int = 0,
    @SerialName("has_cover") val hasCover: Boolean = false,
    /** The viewer's place in the whole book. */
    @SerialName("position_seconds") val positionSeconds: Double? = null,
    val speed: Float? = null,
    val finished: Boolean = false,
) {
    val coverPath: String? get() = if (hasCover) "/api/audiobooks/books/$id/cover" else null

    /** How far the viewer got, `0..1`. */
    val fraction: Float
        get() = when {
            finished -> 1f
            positionSeconds != null && durationSeconds > 0 -> (positionSeconds / durationSeconds).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }

    val inProgress: Boolean get() = !finished && (positionSeconds ?: 0.0) > 0.0
}

/** One audio file of a book; files play one after another. */
@Serializable
data class AudiobookFile(
    val id: String = "",
    val position: Int = 0,
    /** Where the file starts in the whole book. */
    @SerialName("offset_seconds") val offsetSeconds: Double = 0.0,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    val name: String = "",
    /** False: the server converts the stream, and seeking asks again with `?start=`. */
    val native: Boolean = true,
) {
    /** Server-relative stream path from [start] seconds of this file (sent only for converted ones). */
    fun streamPath(start: Double = 0.0): String {
        val base = "/api/audiobooks/files/$id/stream"
        return if (!native && start > 0.5) "$base?start=${"%.1f".format(java.util.Locale.ROOT, start)}" else base
    }
}

@Serializable
data class BookChapter(
    val title: String = "",
    @SerialName("start_seconds") val startSeconds: Double = 0.0,
)

@Serializable
data class Bookmark(
    val id: String = "",
    @SerialName("position_seconds") val positionSeconds: Double = 0.0,
    val note: String? = null,
)

/** `GET /api/audiobooks/books/{id}`. */
@Serializable
data class AudiobookDetail(
    val book: Audiobook = Audiobook(),
    val files: List<AudiobookFile> = emptyList(),
    val chapters: List<BookChapter> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
) {
    /** Length of the whole book: the book's own figure, or the files'. */
    val duration: Double
        get() = if (book.durationSeconds > 0) book.durationSeconds else files.lastOrNull()?.let { it.offsetSeconds + it.durationSeconds } ?: 0.0

    /** The file playing at [seconds] of the book, and the time in it. */
    fun locate(seconds: Double): Pair<Int, Double>? {
        if (files.isEmpty()) return null
        val s = seconds.coerceAtLeast(0.0)
        val index = files.indexOfLast { it.offsetSeconds <= s + 0.001 }.coerceAtLeast(0)
        val file = files[index]
        // Past the end of the last file: its end.
        return index to (s - file.offsetSeconds).coerceAtLeast(0.0).coerceAtMost(file.durationSeconds.coerceAtLeast(0.0))
    }

    /** The chapter at [seconds] of the book, or -1. */
    fun chapterAt(seconds: Double): Int = chapters.indexOfLast { it.startSeconds <= seconds + 0.5 }

    /** Where listening resumes: the saved place, or the start when finished or at the very end. */
    fun resumeAt(): Double {
        val position = book.positionSeconds ?: 0.0
        return if (book.finished || position >= duration - 5.0) 0.0 else position.coerceAtLeast(0.0)
    }
}

/** `PUT /api/audiobooks/books/{id}/progress`: null fields are left out. */
@Serializable
data class AudiobookProgress(
    @SerialName("position_seconds") val positionSeconds: Double,
    val finished: Boolean? = null,
    val speed: Float? = null,
) {
    companion object {
        fun at(position: Double, speed: Float) =
            AudiobookProgress(position.coerceAtLeast(0.0), speed = speed.coerceIn(SPEED_MIN, SPEED_MAX))

        /** "Mark as heard" (or, with false, as not heard: back to 0). */
        fun mark(finished: Boolean, position: Double) =
            AudiobookProgress(if (finished) position.coerceAtLeast(0.0) else 0.0, finished = finished)
    }
}

@Serializable
internal data class BookmarkRequest(
    @SerialName("position_seconds") val positionSeconds: Double,
    val note: String? = null,
)

/** Server range of the playback speed. */
const val SPEED_MIN = 0.5f
const val SPEED_MAX = 3.0f

/** Speeds offered by the speed button, in order (desktop audiobook.rs). */
val BOOK_SPEEDS = listOf(0.75f, 1.0f, 1.1f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f)

/** "1×", "1.25×", "1.5×". */
fun speedLabel(speed: Float): String =
    "%.2f".format(java.util.Locale.ROOT, speed).trimEnd('0').trimEnd('.') + "×"

/** List filters of a book library (`?filter=`). */
enum class BookFilter(val value: String?) { All(null), InProgress("in_progress"), Unheard("unheard"), Finished("finished") }

/** List sorts of an audiobook library (`?sort=`). */
enum class BookSort(val value: String) { Title("title"), Author("author"), Series("series"), Recent("recent"), Listened("listened") }
