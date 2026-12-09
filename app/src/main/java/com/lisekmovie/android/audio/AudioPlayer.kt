package com.lisekmovie.android.audio

import android.content.ComponentName
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.data.Heartbeat
import com.lisekmovie.android.data.Lyrics
import com.lisekmovie.android.data.Track
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/** One entry of the queue: [uid] tells two plays of the same track apart. */
data class QueueEntry(val uid: String, val track: Track)

enum class Repeat { Off, All, One }

/** What the music player shows. Positions are in seconds of the whole track. */
data class AudioState(
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val position: Double = 0.0,
    val duration: Double? = null,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.Off,
    val error: String? = null,
) {
    val current: Track? get() = queue.getOrNull(index)?.track
    val active: Boolean get() = current != null
}

/**
 * The music player (desktop apps/desktop/src/audio.rs): a queue of tracks played by one
 * ExoPlayer that lives as long as the app process. [AudioService] puts it in a
 * MediaSession, so it keeps playing in the background with a notification, lock-screen,
 * headset and TV remote controls.
 *
 * - Streams and covers go through the app's HTTP client that adds the session header, so
 *   the token is never in a URL.
 * - Native files seek with HTTP ranges. Converted ones (`native: false`) are reopened with
 *   `?start=`, and an offset keeps the shown position.
 * - Reports `POST /api/activity/heartbeat` every 30 s while playing, on pause and when a
 *   track is left or ends, as the desktop player does.
 *
 * Call from the main thread.
 */
@OptIn(UnstableApi::class)
class AudioPlayer(private val app: LisekApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> get() = mutable

    /** Like flags changed in this session, by track id; lists show these over their own. */
    private val likesMutable = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val likes: StateFlow<Map<String, Boolean>> get() = likesMutable

    /** Lyrics by track id (null: the track has none). */
    private val lyricsCache = mutableMapOf<String, Lyrics?>()

    private var playerOrNull: ExoPlayer? = null
    private var controller: ListenableFuture<MediaController>? = null
    private var ticker: Job? = null

    /** Tracks by queue uid; offsets of converted streams reopened at a position. */
    private val tracks = mutableMapOf<String, Track>()
    private val offsets = mutableMapOf<String, Double>()

    /** The entry being played and its last known position, for the "left" report. */
    private var lastUid: String? = null
    private var lastPosition = 0.0
    private var sinceBeat = 0

    /** The ExoPlayer, created on first use. */
    val player: ExoPlayer
        get() = playerOrNull ?: createPlayer().also { playerOrNull = it }

    private fun createPlayer(): ExoPlayer {
        val dataSource = OkHttpDataSource.Factory(app.mediaHttp)
        return ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .also { it.addListener(listener) }
    }

    fun isLiked(track: Track): Boolean = likesMutable.value[track.id] ?: track.liked

    // ---- queue -------------------------------------------------------------

    /** Replaces the queue with [list] and plays from [index]; [shuffle] plays it in random order. */
    fun play(list: List<Track>, index: Int = 0, shuffle: Boolean = false) {
        if (list.isEmpty()) return
        app.book.yieldToMusic()
        leave()
        tracks.clear()
        offsets.clear()
        val items = list.map(::newItem)
        val p = player
        p.shuffleModeEnabled = shuffle
        val start = if (shuffle) (list.indices).random() else index.coerceIn(list.indices)
        p.setMediaItems(items, start, 0)
        p.prepare()
        p.play()
        bindService()
        publish(error = null)
    }

    /** Appends to the queue; starts playing if nothing was queued. */
    fun enqueue(list: List<Track>) {
        if (list.isEmpty()) return
        val p = player
        if (p.mediaItemCount == 0 || app.book.state.value.active) {
            play(list)
            return
        }
        p.addMediaItems(list.map(::newItem))
        publish()
    }

    /** Plays [list] right after the current track. */
    fun playNext(list: List<Track>) {
        val p = player
        if (p.mediaItemCount == 0 || app.book.state.value.active) {
            play(list)
            return
        }
        p.addMediaItems(p.currentMediaItemIndex + 1, list.map(::newItem))
        publish()
    }

    fun removeAt(index: Int) {
        val p = playerOrNull ?: return
        if (index !in 0 until p.mediaItemCount) return
        if (index == p.currentMediaItemIndex && p.mediaItemCount == 1) {
            close()
            return
        }
        p.getMediaItemAt(index).mediaId.let { tracks.remove(it); offsets.remove(it) }
        p.removeMediaItem(index)
        publish()
    }

    fun jumpTo(index: Int) {
        val p = playerOrNull ?: return
        if (index !in 0 until p.mediaItemCount) return
        p.seekTo(index, 0)
        p.play()
    }

    // ---- transport ---------------------------------------------------------

    fun togglePause() {
        val p = playerOrNull ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekTo(p.currentMediaItemIndex, 0)
            p.play()
        } else if (p.playbackState == Player.STATE_IDLE) {
            p.prepare()
            p.play()
        } else {
            p.playWhenReady = !p.playWhenReady
        }
    }

    /** Pauses (a video starts). */
    fun pause() {
        playerOrNull?.takeIf { it.playWhenReady }?.pause()
    }

    fun next() {
        val p = playerOrNull ?: return
        if (p.hasNextMediaItem()) p.seekToNextMediaItem()
    }

    /** Like other players: restarts the track after 3 seconds, else goes to the previous one. */
    fun previous() {
        val p = playerOrNull ?: return
        if (position() > 3.0 || !p.hasPreviousMediaItem()) seekTo(0.0) else p.seekToPreviousMediaItem()
    }

    fun seekBy(seconds: Double) = seekTo((position() + seconds).coerceAtLeast(0.0))

    fun seekTo(seconds: Double) {
        val p = playerOrNull ?: return
        val item = p.currentMediaItem ?: return
        val track = tracks[item.mediaId] ?: return
        val target = track.durationSeconds?.let { seconds.coerceAtMost(it - 1) } ?: seconds
        if (track.native) {
            p.seekTo((target.coerceAtLeast(0.0) * 1000).toLong())
        } else {
            // A converted stream is reopened at the position (desktop: load_current(start)).
            val uid = item.mediaId
            offsets[uid] = if (target > 0.5) target else 0.0
            val index = p.currentMediaItemIndex
            p.replaceMediaItem(index, mediaItem(uid, track, target))
            p.seekTo(index, 0)
            p.prepare()
        }
        publish()
    }

    fun setShuffle(on: Boolean) {
        playerOrNull?.shuffleModeEnabled = on
        publish()
    }

    fun cycleRepeat() {
        val p = playerOrNull ?: return
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        publish()
    }

    /** Stops, reports the current track as left and empties the queue. */
    fun close() {
        leave()
        playerOrNull?.let {
            it.stop()
            it.clearMediaItems()
        }
        tracks.clear()
        offsets.clear()
        lastUid = null
        controller?.let(MediaController::releaseFuture)
        controller = null
        mutable.value = AudioState()
    }

    /** Signed out or another server: the queue belongs to the old session. */
    fun sessionChanged() {
        if (mutable.value.active) close()
        likesMutable.value = emptyMap()
        lyricsCache.clear()
    }

    // ---- likes and lyrics ----------------------------------------------------

    suspend fun setLiked(track: Track, liked: Boolean) {
        app.api.likeTrack(track.id, liked)
        likesMutable.value = likesMutable.value + (track.id to liked)
    }

    suspend fun lyrics(track: Track): Lyrics? {
        if (lyricsCache.containsKey(track.id)) return lyricsCache[track.id]
        val lyrics = if (track.hasLyrics) app.api.lyrics(track.id) else null
        lyricsCache[track.id] = lyrics
        return lyrics
    }

    // ---- internals -------------------------------------------------------------

    private fun newItem(track: Track): MediaItem {
        val uid = UUID.randomUUID().toString()
        tracks[uid] = track
        return mediaItem(uid, track, 0.0)
    }

    private fun mediaItem(uid: String, track: Track, start: Double): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setAlbumArtist(track.albumArtist.ifEmpty { null })
            .setTrackNumber(track.trackNumber)
            .setArtworkUri(track.coverPath?.let(app.api::absolute)?.toUri())
            .setDurationMs(track.durationSeconds?.let { (it * 1000).toLong() })
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setExtras(Bundle().apply { putString(EXTRA_TRACK_ID, track.id) })
            .build()
        return MediaItem.Builder()
            .setMediaId(uid)
            .setUri(app.api.absolute(track.streamPath(start)))
            .setMediaMetadata(metadata)
            .build()
    }

    /** Position in the whole track: the player's position plus the reopened stream's offset. */
    private fun position(): Double {
        val p = playerOrNull ?: return 0.0
        val uid = p.currentMediaItem?.mediaId ?: return 0.0
        return p.currentPosition.coerceAtLeast(0) / 1000.0 + (offsets[uid] ?: 0.0)
    }

    private fun duration(): Double? {
        val p = playerOrNull ?: return null
        val uid = p.currentMediaItem?.mediaId ?: return null
        tracks[uid]?.durationSeconds?.let { return it }
        val d = p.duration
        return if (d == C.TIME_UNSET) null else d / 1000.0 + (offsets[uid] ?: 0.0)
    }

    private fun publish(error: String? = mutable.value.error) {
        val p = playerOrNull ?: return
        val queue = (0 until p.mediaItemCount).mapNotNull { i ->
            val uid = p.getMediaItemAt(i).mediaId
            tracks[uid]?.let { QueueEntry(uid, it) }
        }
        mutable.value = AudioState(
            queue = queue,
            index = if (queue.isEmpty()) -1 else p.currentMediaItemIndex,
            playing = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            position = position(),
            duration = duration(),
            shuffle = p.shuffleModeEnabled,
            repeat = when (p.repeatMode) {
                Player.REPEAT_MODE_ALL -> Repeat.All
                Player.REPEAT_MODE_ONE -> Repeat.One
                else -> Repeat.Off
            },
            error = error,
        )
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // The track that was playing is left (or ended, when it played to its end).
            val previous = lastUid
            if (previous != null && previous != mediaItem?.mediaId) {
                val ended = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                tracks[previous]?.let { beat(it, if (ended) it.durationSeconds ?: lastPosition else lastPosition, playing = false, ended = true) }
            }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                tracks[mediaItem?.mediaId]?.let { beat(it, it.durationSeconds ?: lastPosition, playing = false, ended = true) }
            }
            lastUid = mediaItem?.mediaId
            lastPosition = 0.0
            sinceBeat = 0
            publish(error = null)
            if (playerOrNull?.isPlaying == true) current()?.let { beat(it, 0.0, playing = true) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            publish()
            val p = playerOrNull ?: return
            if (isPlaying) {
                lastUid = p.currentMediaItem?.mediaId
                startTicker()
                current()?.let { beat(it, position(), playing = true) }
            } else {
                ticker?.cancel()
                // A pause is reported; the end of a track is reported by its transition or STATE_ENDED.
                if (p.playbackState == Player.STATE_READY && !p.playWhenReady) {
                    current()?.let { beat(it, position(), playing = false) }
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                current()?.let { beat(it, it.durationSeconds ?: position(), playing = false, ended = true) }
                lastUid = null
            }
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            publish(error = error.errorCodeName)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = publish()
        override fun onRepeatModeChanged(repeatMode: Int) = publish()
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = publish()
    }

    private fun current(): Track? = playerOrNull?.currentMediaItem?.mediaId?.let { tracks[it] }

    /** Every second: the shown position; every 30 s: a heartbeat. */
    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                lastPosition = position()
                publish()
                if (++sinceBeat >= HEARTBEAT_SECONDS) {
                    sinceBeat = 0
                    current()?.let { beat(it, lastPosition, playing = true) }
                }
            }
        }
    }

    /** The "let go of it" report of the current track (desktop beat_left). */
    private fun leave() {
        val p = playerOrNull ?: return
        if (p.mediaItemCount == 0) return
        current()?.let { beat(it, position(), playing = false, ended = true) }
        lastUid = null
    }

    private fun beat(track: Track, position: Double, playing: Boolean, ended: Boolean = false) {
        val beat = Heartbeat(
            kind = "music",
            subjectId = track.id,
            positionSeconds = position.coerceAtLeast(0.0),
            durationSeconds = track.durationSeconds,
            playing = playing,
            ended = ended,
        )
        app.appScope.launch { runCatching { app.api.heartbeat(beat) } }
    }

    /** Binds [AudioService], so the session (notification, controls) lives while audio plays. */
    internal fun bindService() {
        if (controller != null) return
        val token = SessionToken(app, ComponentName(app, AudioService::class.java))
        controller = MediaController.Builder(app, token).buildAsync()
    }

    internal fun unbindService() {
        controller?.let(MediaController::releaseFuture)
        controller = null
    }

    companion object {
        const val EXTRA_TRACK_ID = "lisek.track_id"
        private const val HEARTBEAT_SECONDS = 30
    }
}
