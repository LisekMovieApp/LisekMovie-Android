package com.lisekmovie.android.audio

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.data.AudiobookDetail
import com.lisekmovie.android.data.AudiobookProgress
import com.lisekmovie.android.data.BOOK_SPEEDS
import com.lisekmovie.android.data.Bookmark
import com.lisekmovie.android.data.SPEED_MAX
import com.lisekmovie.android.data.SPEED_MIN
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the audiobook player shows. Positions are in book time. */
data class BookState(
    val detail: AudiobookDetail? = null,
    val position: Double = 0.0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val speed: Float = 1f,
    val finished: Boolean = false,
    val error: String? = null,
) {
    val active: Boolean get() = detail != null
    val duration: Double get() = detail?.duration ?: 0.0
    val chapter: Int get() = detail?.chapterAt(position) ?: -1
}

/**
 * The audiobook player (desktop apps/desktop/src/audiobook.rs): one book, its files played
 * one after another by the app's ExoPlayer, so the media session, notification and remote
 * controls of the music player serve it too. Music and a book never play together.
 *
 * - Converted files (`native: false`) are reopened with `?start=`, like music.
 * - Saves `PUT /api/audiobooks/books/{id}/progress` (place and speed) every 30 s while
 *   playing, on pause, on seek, on a speed change, when closed, and with `finished` at the
 *   end of the last file.
 *
 * Call from the main thread.
 */
@OptIn(UnstableApi::class)
class BookPlayer(private val app: LisekApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(BookState())
    val state: StateFlow<BookState> get() = mutable

    private var ticker: Job? = null
    private var sinceSave = 0
    private var listening = false

    /** Start of the stream of the current file, for a converted file reopened at a place. */
    private var offset = 0.0

    private val detail: AudiobookDetail? get() = mutable.value.detail

    private val player get() = app.audio.player

    /** Starts [book] at [at] seconds of the book (default: where the viewer stopped). */
    fun start(book: AudiobookDetail, at: Double = book.resumeAt()) {
        if (book.files.isEmpty()) return
        if (detail != null && detail?.book?.id != book.book.id) close()
        app.audio.close()
        if (!listening) {
            player.addListener(listener)
            listening = true
        }
        val speed = (book.book.speed ?: mutable.value.speed.takeIf { detail?.book?.id == book.book.id } ?: 1f)
            .coerceIn(SPEED_MIN, SPEED_MAX)
        mutable.value = BookState(detail = book, position = at, speed = speed)
        loadAt(at)
        app.audio.bindService()
    }

    /** Whether [bookId] is the book loaded in the player. */
    fun isLoaded(bookId: String) = detail?.book?.id == bookId

    fun togglePause() {
        val d = detail ?: return
        val p = player
        when {
            mutable.value.finished || p.playbackState == Player.STATE_ENDED -> {
                mutable.value = mutable.value.copy(finished = false)
                loadAt(0.0)
            }
            p.playbackState == Player.STATE_IDLE -> loadAt(position())
            else -> p.playWhenReady = !p.playWhenReady
        }
        if (d.files.isNotEmpty()) publish()
    }

    fun pause() {
        if (detail == null) return
        player.takeIf { it.playWhenReady }?.pause()
    }

    fun skip(seconds: Double) = seekTo(position() + seconds)

    /** Like other players: the chapter's start, or the one before when near its start. */
    fun previousChapter() {
        val d = detail ?: return
        val now = position()
        val i = d.chapterAt(now)
        val target = when {
            i < 0 -> 0.0
            now - d.chapters[i].startSeconds > 3.0 || i == 0 -> d.chapters[i].startSeconds
            else -> d.chapters[i - 1].startSeconds
        }
        seekTo(target)
    }

    fun nextChapter() {
        val d = detail ?: return
        val now = position()
        d.chapters.firstOrNull { it.startSeconds > now + 0.5 }?.let { seekTo(it.startSeconds) }
    }

    fun seekTo(seconds: Double) {
        val d = detail ?: return
        val target = seconds.coerceIn(0.0, (d.duration - 1).coerceAtLeast(0.0))
        val (index, inside) = d.locate(target) ?: return
        val p = player
        val file = d.files[index]
        if (index == p.currentMediaItemIndex && file.native && p.mediaItemCount == d.files.size) {
            p.seekTo(index, (inside * 1000).toLong())
        } else if (file.native && p.mediaItemCount == d.files.size) {
            offset = 0.0
            p.seekTo(index, (inside * 1000).toLong())
        } else {
            loadAt(target, play = p.playWhenReady || p.playbackState == Player.STATE_ENDED)
        }
        mutable.value = mutable.value.copy(position = target, finished = false)
        save()
    }

    fun cycleSpeed() {
        val current = mutable.value.speed
        val next = BOOK_SPEEDS.firstOrNull { it > current + 0.01f } ?: BOOK_SPEEDS.first()
        setSpeed(next)
    }

    fun setSpeed(speed: Float) {
        val s = speed.coerceIn(SPEED_MIN, SPEED_MAX)
        mutable.value = mutable.value.copy(speed = s)
        if (detail != null) {
            player.setPlaybackSpeed(s)
            save()
        }
    }

    suspend fun addBookmark(): Bookmark? {
        val d = detail ?: return null
        val bookmark = app.api.addBookmark(d.book.id, position())
        updateDetail { it.copy(bookmarks = (it.bookmarks + bookmark).sortedBy { b -> b.positionSeconds }) }
        return bookmark
    }

    suspend fun deleteBookmark(bookmark: Bookmark) {
        app.api.deleteBookmark(bookmark.id)
        updateDetail { it.copy(bookmarks = it.bookmarks.filterNot { b -> b.id == bookmark.id }) }
    }

    /** Saves the place and stops. */
    fun close() {
        if (detail == null) return
        save()
        ticker?.cancel()
        app.audio.player.let {
            it.stop()
            it.clearMediaItems()
        }
        mutable.value = BookState(speed = mutable.value.speed)
        app.audio.unbindService()
    }

    /** Music starts: the book is saved and stopped, without touching the player. */
    internal fun yieldToMusic() {
        if (detail == null) return
        save()
        ticker?.cancel()
        mutable.value = BookState(speed = mutable.value.speed)
        app.audio.player.setPlaybackSpeed(1f)
    }

    /** Signed out or another server: the book belongs to the old session. */
    fun sessionChanged() {
        if (detail != null) close()
    }

    // ---- internals -------------------------------------------------------------

    private fun updateDetail(change: (AudiobookDetail) -> AudiobookDetail) {
        val d = detail ?: return
        mutable.value = mutable.value.copy(detail = change(d))
    }

    /** Loads the files and starts at [seconds] of the book. */
    private fun loadAt(seconds: Double, play: Boolean = true) {
        val d = detail ?: return
        val (index, inside) = d.locate(seconds) ?: return
        val file = d.files[index]
        val reopened = !file.native && inside > 0.5
        offset = if (reopened) inside else 0.0
        val items = d.files.mapIndexed { i, f -> item(d, i, if (i == index && reopened) inside else 0.0) }
        val p = player
        p.setMediaItems(items, index, if (file.native) (inside * 1000).toLong() else 0L)
        p.setPlaybackSpeed(mutable.value.speed)
        p.prepare()
        p.playWhenReady = play
        mutable.value = mutable.value.copy(error = null)
    }

    private fun item(d: AudiobookDetail, index: Int, start: Double): MediaItem {
        val file = d.files[index]
        val book = d.book
        val metadata = MediaMetadata.Builder()
            .setTitle(book.title)
            .setArtist(book.author)
            .setAlbumTitle(book.series)
            .setArtworkUri(book.coverPath?.let(app.api::absolute)?.toUri())
            .setDurationMs((file.durationSeconds * 1000).toLong())
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()
        return MediaItem.Builder()
            .setMediaId(PREFIX + file.id)
            .setUri(app.api.absolute(file.streamPath(start)))
            .setMediaMetadata(metadata)
            .build()
    }

    /** Place in the whole book. */
    private fun position(): Double {
        val d = detail ?: return 0.0
        val p = player
        val id = p.currentMediaItem?.mediaId ?: return mutable.value.position
        if (!id.startsWith(PREFIX)) return mutable.value.position
        val file = d.files.getOrNull(p.currentMediaItemIndex) ?: return mutable.value.position
        return file.offsetSeconds + offset + p.currentPosition.coerceAtLeast(0) / 1000.0
    }

    private fun ours(): Boolean = detail != null && player.currentMediaItem?.mediaId?.startsWith(PREFIX) == true

    private fun publish(error: String? = mutable.value.error) {
        if (!ours()) return
        val p = player
        mutable.value = mutable.value.copy(
            position = position(),
            playing = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            error = error,
        )
    }

    private fun save() {
        val d = detail ?: return
        val progress = AudiobookProgress.at(position(), mutable.value.speed)
        val id = d.book.id
        app.appScope.launch { runCatching { app.api.audiobookProgress(id, progress) } }
        sinceSave = 0
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!ours()) return
            // The next file starts at its own beginning.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) offset = 0.0
            publish(error = null)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!ours()) return
            publish()
            val p = player
            if (isPlaying) {
                startTicker()
            } else {
                ticker?.cancel()
                if (p.playbackState == Player.STATE_READY && !p.playWhenReady) save()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!ours()) return
            if (playbackState == Player.STATE_ENDED) {
                // The end of the book.
                val d = detail ?: return
                mutable.value = mutable.value.copy(finished = true, playing = false, position = d.duration)
                val progress = AudiobookProgress(d.duration, finished = true, speed = mutable.value.speed)
                val id = d.book.id
                app.appScope.launch { runCatching { app.api.audiobookProgress(id, progress) } }
                return
            }
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!ours()) return
            publish(error = error.errorCodeName)
        }
    }

    /** Every second: the shown place; every 30 s: a save. */
    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                publish()
                if (++sinceSave >= SAVE_SECONDS) save()
            }
        }
    }

    companion object {
        private const val PREFIX = "book:"
        private const val SAVE_SECONDS = 30
        const val SKIP_BACK = 15.0
        const val SKIP_FORWARD = 30.0
    }
}
