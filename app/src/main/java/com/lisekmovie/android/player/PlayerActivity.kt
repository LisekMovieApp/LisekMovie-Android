package com.lisekmovie.android.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.NextEpisode
import com.lisekmovie.android.data.PlaybackPrefs
import com.lisekmovie.android.data.PlaybackProgress
import com.lisekmovie.android.data.StartRequest
import com.lisekmovie.android.data.StartResponse
import com.lisekmovie.android.data.isTemporary
import com.lisekmovie.android.remote.VideoScreen
import com.lisekmovie.android.ui.errorMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Countdown before the next episode starts by itself. */
internal const val NEXT_UP_SECONDS = 10

/**
 * Full-screen video player (Media3 ExoPlayer with the controls of [PlayerUi]).
 *
 * Flow (LisekMovie-Desktop docs/SERVER_API.md §6): start a playback session
 * with this device's decoders, play `stream_url` (direct file with Range, or
 * HLS when the server transcodes), report `play`/`pause`/`seek`, heartbeat
 * on the server's interval, and a final `stop` or `ended` when leaving.
 * The stream URL carries an item-scoped `?ticket=`, so no session token is
 * given to the player.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity(), VideoScreen {
    override val videoPlayer: Player? get() = player

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    /** Language the screen was built in; another one (changed account) rebuilds it. */
    private var builtLanguage = ""

    private fun followLanguage() {
        builtLanguage = AppLanguage.current(this)
        lifecycleScope.launch {
            (application as LisekApp).languageChanges.collect {
                if (AppLanguage.current(this@PlayerActivity) != builtLanguage) recreate()
            }
        }
    }
    private val app get() = application as LisekApp
    private lateinit var ui: PlayerUi
    private var player: ExoPlayer? = null
    private var session: StartResponse? = null
    private var heartbeat: Job? = null
    private var heartbeatSeconds = DEFAULT_HEARTBEAT
    private var finished = false

    /** Audio stream picked in this screen; null: the server's choice. */
    private var audioIndex: Int? = null
    private var quality = Quality.Original
    private var next: NextEpisode? = null

    /** The item whose title and next episode the controls show. */
    private var shownItem: String? = null
    private var countdown: Job? = null

    /** A new video: apply the subtitle settings (a restart for audio or quality keeps the viewer's pick). */
    private var resetTracks = true

    /** Subtitles picked on the details page: a track id, "" for none; null follows the settings. */
    private var subtitlePick: String? = null

    /** The quality the viewer picked; [quality] may be lower after stalls. */
    private var chosenQuality = Quality.Original

    /** The viewer picked a quality here: no automatic changes. */
    private var qualityLocked = false

    /** The server gave no lower quality of this video: the original plays instead of [chosenQuality]. */
    private var originalOnly = false

    /** Streams in a row that broke before their first picture, and whether this one showed one. */
    private var deadStarts = 0
    private var shown = false

    /** The last session and where it was, to start again after the stream broke. */
    private var lastSession: StartResponse? = null
    private var lastPosition = 0L
    private var reconnect: Job? = null

    private val stalls = StallTracker(STALL_WINDOW_MS, SETTLE_MS)
    private var stallWatch: Job? = null

    /** For the statistics. */
    private var decoderName: String? = null
    private var bandwidth = 0L
    private val history = StatsHistory()

    /** Stream address and the size of the file behind it, when the server says it. */
    @Volatile
    private var streamBytes: Pair<String, Long>? = null

    /** Set when watching together. */
    private var together: WatchTogether? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A video takes over from the music player (desktop does the same).
        app.audio.pause()
        app.book.pause()
        followLanguage()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        quality = Quality.saved(this)
        chosenQuality = quality
        ui = PlayerUi(this, app).also {
            it.quality = quality
            it.onQuality = ::changeQuality
            it.onStats = ::buildStats
            it.onNextDismiss = ::dismissNext
            it.onActivity = { autoAdvances = 0 }
        }

        val itemId = intent.getStringExtra(EXTRA_ITEM_ID) ?: return finish()
        if (intent.hasExtra(EXTRA_AUDIO)) audioIndex = intent.getIntExtra(EXTRA_AUDIO, 0)
        subtitlePick = intent.getStringExtra(EXTRA_SUBTITLE)
        intent.getStringExtra(EXTRA_ROOM)?.let { code -> together = WatchTogether(this, app, ui, code) { player } }
        val startAt = if (intent.hasExtra(EXTRA_START_AT)) intent.getDoubleExtra(EXTRA_START_AT, 0.0) else null
        start(itemId, startOver = intent.getBooleanExtra(EXTRA_START_OVER, false), startAt = startAt)
    }

    private fun start(itemId: String, startOver: Boolean, startAt: Double? = null) {
        lifecycleScope.launch {
            val response = try {
                startSession(itemId, startRequest(startAt, startOver)) ?: return@launch
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A restart (lower quality, new track) while the network is down: reconnect
                // from the same place instead of closing the player.
                if (lastSession != null && e.isTemporary()) {
                    beginReconnect(itemId, startAt ?: if (startOver) 0.0 else null)
                    return@launch
                }
                fail(e)
                return@launch
            }
            // No stream picked yet: ask again for the first preferred audio language the file has.
            if (audioIndex == null) {
                val wanted = PlaybackPrefs.pickAudio(response.audioTracks, response.selectedAudioStreamIndex)
                if (wanted != null) {
                    audioIndex = wanted
                    stopUnplayed(response)
                    start(itemId, startOver, startAt ?: response.positionSeconds)
                    return@launch
                }
            }
            session = response
            showSession(response)
            play(response)
        }
    }

    // ---- getting a broken stream back ----------------------------------------------

    /**
     * The stream broke (network, WireGuard, server restart): start again where it stopped.
     * With [itemId], a start of that item (restart, next episode) failed: try it again at
     * [startAt] (null: where the server has it).
     */
    private fun beginReconnect(itemId: String? = null, startAt: Double? = null) {
        if (reconnect?.isActive == true || isFinishing || isDestroyed || finished) return
        val old = session ?: lastSession ?: return fail()
        val target = itemId ?: old.itemId
        val at = if (itemId != null) startAt else lastPosition / 1000.0
        heartbeat?.cancel()
        if (itemId == null) stopUnplayed(old.copy(positionSeconds = at ?: 0.0))
        session = null
        stalls.clear()
        player?.stop()
        // The connection is fine, the server's stream was not: this is still the start.
        val stillStarting = !shown && (originalOnly || (deadStarts > 0 && quality != Quality.Original))
        reconnect = lifecycleScope.launch {
            for (attempt in 1..RECONNECT_ATTEMPTS) {
                if (attempt > 1 || !stillStarting) {
                    ui.reconnecting = getString(R.string.player_reconnecting) to
                        getString(R.string.player_reconnect_attempt, attempt, RECONNECT_ATTEMPTS)
                }
                val wait = RECONNECT_DELAYS[minOf(attempt - 1, RECONNECT_DELAYS.size - 1)] * 1000L
                // Sooner when the network comes back.
                kotlinx.coroutines.withTimeoutOrNull(wait) {
                    com.lisekmovie.android.data.NetworkState.back.first()
                }
                val response = try {
                    startSession(target, startRequest(startAt = at, startOver = false)) ?: return@launch
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e.isTemporary()) continue
                    ui.reconnecting = null
                    return@launch fail(e)
                }
                ui.reconnecting = null
                session = response
                showSession(response)
                play(response)
                if (originalOnly) {
                    ui.showNotice(getString(R.string.player_original_only))
                } else if (!stillStarting) {
                    ui.showNotice(getString(R.string.player_reconnected))
                }
                return@launch
            }
            ui.reconnecting = null
            fail()
        }
    }

    /**
     * Starts a server session. The request is not cancelled when the screen closes, so a
     * session that arrives after that is still stopped on the server; then this gives null.
     */
    private suspend fun startSession(itemId: String, request: StartRequest): StartResponse? =
        withContext(NonCancellable) {
            val response = try {
                app.api.startPlayback(itemId, request)
            } catch (e: ApiException) {
                if (e.code != "transcode_limit_exceeded" || quality == Quality.Original) throw e
                // Too large for the server to convert.
                playOriginal()
                app.api.startPlayback(itemId, request.copy(maxHeight = null, maxBitrateKbps = null))
            }
            if (isFinishing || isDestroyed || finished) {
                stopUnplayed(response)
                null
            } else {
                response
            }
        }

    private fun startRequest(startAt: Double?, startOver: Boolean) = StartRequest(
        client = Capabilities.detect(this),
        startPositionSeconds = startAt ?: if (startOver) 0.0 else null,
        audioStreamIndex = audioIndex,
        maxHeight = quality.maxHeight,
        maxBitrateKbps = quality.maxBitrateKbps,
        subtitle = subtitlePick?.takeIf { it.isNotEmpty() },
    )

    /** No lower quality of this video: the original from now on. The viewer's choice stays for the next one. */
    private fun playOriginal() {
        quality = Quality.Original
        originalOnly = true
        deadStarts = 0
        ui.quality = quality
        ui.showNotice(getString(R.string.player_original_only))
    }

    /** Notes stalls and acts on them once a second while a session plays. */
    private fun watchStalls() {
        stallWatch?.cancel()
        stallWatch = lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                val p = player ?: continue
                if (session != null && p.playbackState == Player.STATE_READY) lastPosition = p.currentPosition.coerceAtLeast(0L)
                onBuffering(p.playbackState == Player.STATE_BUFFERING)
                history.add(p.totalBufferedDuration / 1000f, bandwidth.toFloat())
                val since = stalls.since ?: continue
                val stalled = android.os.SystemClock.elapsedRealtime() - since
                if (stalled >= DEAD_STALL_MS) {
                    beginReconnect()
                    continue
                }
                val now = android.os.SystemClock.elapsedRealtime()
                if (stalls.recent(now) >= STALLS_TO_LOWER || stalls.lasting(now) >= LONG_STALL_MS) lowerQuality()
            }
        }
    }

    private fun onBuffering(buffering: Boolean) {
        val p = player ?: return
        when {
            p.playbackState == Player.STATE_READY -> stalls.ready()
            !buffering || !p.playWhenReady || session == null -> stalls.paused()
            else -> stalls.buffering(android.os.SystemClock.elapsedRealtime())
        }
    }

    /** One step down after stalls, unless the viewer picked the quality here. */
    private fun lowerQuality() {
        if (qualityLocked || originalOnly || session == null) return
        val offered = Quality.offered(session?.sourceHeight)
        val lower = offered.dropWhile { it != quality }.drop(1).firstOrNull() ?: return
        if ((lower.maxHeight ?: Int.MAX_VALUE) < Quality.P480.maxHeight!!) return
        quality = lower
        ui.quality = lower
        ui.showNotice(getString(R.string.player_quality_lowered, lower.id))
        restart()
    }

    /** The file's picture as the details page names it ("4K · HEVC · HDR10"), for the statistics. */
    private var sourceVideo: Pair<String, String?>? = null
    private var sourceVideoLoading = false

    private fun loadSourceVideo(itemId: String) {
        if (sourceVideo?.first == itemId || sourceVideoLoading) return
        sourceVideoLoading = true
        lifecycleScope.launch {
            val label = runCatching { app.api.itemDetails(itemId).video?.label }.getOrNull()?.takeIf { it.isNotBlank() }
            sourceVideo = itemId to label?.let(::spelledCodecs)
            sourceVideoLoading = false
        }
    }

    private fun buildStats(): PlaybackStats? {
        val s = session ?: lastSession ?: return null
        loadSourceVideo(s.itemId)
        val p = player
        val (mode, modeRating) = when (s.mode) {
            "direct_play" -> getString(R.string.stats_direct) to Rating.Good
            "remux" -> getString(R.string.stats_remux) to Rating.Warn
            else -> getString(R.string.stats_transcode) to Rating.Bad
        }
        val reasons = s.reasons.map(::reasonText).distinct().joinToString(" · ").takeIf { it.isNotEmpty() }
        val delivered = s.delivered

        // Picture: the file, what arrives, how it is decoded and how smoothly.
        val picture = mutableListOf<StatsRow>()
        val lowered = quality != chosenQuality && !originalOnly
        val qualityLabel = if (quality == Quality.Original) getString(R.string.quality_original) else quality.id
        picture += StatsRow(
            getString(R.string.stream_quality),
            if (lowered) "$qualityLabel (${getString(R.string.stats_lowered)})" else qualityLabel,
            if (lowered) Rating.Warn else null,
        )
        sourceVideo?.takeIf { it.first == s.itemId }?.second?.let { picture += StatsRow(getString(R.string.stats_source), it) }
        val videoFormat = p?.videoFormat
        var arriving: String? = null
        if (videoFormat != null && videoFormat.width > 0) {
            val transfer = videoFormat.colorInfo?.colorTransfer
            val hdr = transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG
            val range = when {
                hdr -> "HDR"
                delivered?.toneMapped == true -> getString(R.string.stats_sdr_from_hdr)
                else -> "SDR"
            }
            arriving = listOfNotNull(
                resolutionName(videoFormat.width, videoFormat.height),
                codecName(videoFormat.sampleMimeType ?: videoFormat.codecs),
            ).joinToString(" ") + " · $range" +
                (if (videoFormat.frameRate > 0) " · %.3f fps".format(videoFormat.frameRate).replace(Regex("[.,]?0+ fps$"), " fps") else "")
        } else if (delivered != null && delivered.width > 0) {
            arriving = listOfNotNull(resolutionName(delivered.width, delivered.height), codecName(delivered.videoCodec)).joinToString(" ") +
                if (delivered.toneMapped) " · ${getString(R.string.stats_sdr_from_hdr)}" else ""
        }
        arriving?.let { picture += StatsRow(getString(R.string.stats_arriving), it) }
        val videoBitrate = videoFormat?.bitrate?.takeIf { it > 0 }
        // A file played as it is has no bitrate of its own: its size over its length, sound included.
        val average = streamBytes?.takeIf { it.first == s.streamUrl }?.second?.let { averageBitrate(it, s.durationSeconds) }
        when {
            videoBitrate != null -> picture += StatsRow(getString(R.string.stats_bitrate), "%.1f Mb/s".format(videoBitrate / 1e6))
            average != null -> picture += StatsRow(getString(R.string.stats_bitrate), getString(R.string.stats_average, "%.1f".format(average / 1e6)))
        }
        decoderName?.let { name ->
            val kind = decoderKind(name)
            picture += if (kind.hardware) {
                StatsRow(getString(R.string.stats_decoder), getString(R.string.stats_hardware) + (kind.maker?.let { " ($it)" } ?: ""), Rating.Good)
            } else {
                StatsRow(getString(R.string.stats_decoder), getString(R.string.stats_software), Rating.Warn)
            }
        }
        val counters = p?.videoDecoderCounters?.also { it.ensureUpdated() }
        var droppedShort = "0"
        if (counters != null) {
            val dropped = counters.droppedBufferCount
            val shown = counters.renderedOutputBufferCount + dropped
            val share = if (shown > 0) dropped * 100.0 / shown else 0.0
            droppedShort = dropped.toString()
            picture += StatsRow(
                getString(R.string.stats_dropped),
                if (shown > 0) getString(R.string.stats_dropped_of, dropped, shown, "%.2f".format(share)) else dropped.toString(),
                when {
                    share >= 5 -> Rating.Bad
                    share >= 1 -> Rating.Warn
                    else -> Rating.Good
                },
            )
        }

        // Sound: the track picked in the file and what arrives.
        val sound = mutableListOf<StatsRow>()
        val picked = audioIndex ?: s.selectedAudioStreamIndex
        (if (picked != null) s.audioTracks.firstOrNull { it.index == picked } else s.audioTracks.firstOrNull { it.isDefault })?.let { t ->
            val name = listOfNotNull(codecName(t.codec), channelsName(t.channels)).joinToString(" ")
            val language = trackName(this, t.language, t.title, forced = false)
            sound += StatsRow(getString(R.string.stats_source), listOf(name, language).filter { it.isNotBlank() }.joinToString(" · "))
        }
        val audioFormat = p?.audioFormat
        val audioArriving = if (audioFormat != null) {
            listOfNotNull(codecName(audioFormat.sampleMimeType ?: audioFormat.codecs), channelsName(audioFormat.channelCount)).joinToString(" ")
        } else {
            delivered?.audioCodec?.let { listOfNotNull(codecName(it), channelsName(delivered.audioChannels)).joinToString(" ") }
        }
        audioArriving?.takeIf { it.isNotBlank() }?.let { sound += StatsRow(getString(R.string.stats_arriving), it) }

        // Network: buffer ahead, the network estimate against what the stream needs, stalls.
        val network = mutableListOf<StatsRow>()
        val buffered = (p?.totalBufferedDuration ?: 0L) / 1000.0
        val playing = p?.playWhenReady == true
        network += StatsRow(
            getString(R.string.stats_buffer),
            "%.1f s".format(buffered),
            when {
                !playing -> Rating.Neutral
                buffered < 1.5 -> Rating.Bad
                buffered < 5 -> Rating.Warn
                else -> Rating.Good
            },
        )
        if (bandwidth > 0) {
            val needed = (videoBitrate?.toLong() ?: average)?.toDouble()
            network += StatsRow(
                getString(R.string.stats_network),
                "%.1f Mb/s".format(bandwidth / 1e6) + (needed?.let { " " + getString(R.string.stats_needed, "%.0f".format(maxOf(1.0, it / 1e6))) } ?: ""),
                when {
                    needed == null -> null
                    bandwidth < needed -> Rating.Bad
                    bandwidth < needed * 1.3 -> Rating.Warn
                    else -> Rating.Good
                },
            )
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val recentStalls = stalls.recent(now)
        network += StatsRow(
            getString(R.string.stats_stalls),
            resources.getQuantityString(R.plurals.stats_stalls_value, recentStalls, recentStalls),
            when {
                recentStalls == 0 -> Rating.Neutral
                recentStalls < STALLS_TO_LOWER -> Rating.Warn
                else -> Rating.Bad
            },
        )

        val summary = listOfNotNull(
            getString(
                when (s.mode) {
                    "direct_play" -> R.string.stats_short_direct
                    "remux" -> R.string.stats_short_remux
                    else -> R.string.stats_short_transcode
                },
            ),
            arriving?.substringBefore(" · "),
            getString(R.string.stats_short_buffer, "%.0f".format(buffered)),
            bandwidth.takeIf { it > 0 }?.let { "%.0f Mb/s".format(it / 1e6) },
            getString(R.string.stats_short_dropped, droppedShort),
        ).joinToString(" · ")

        return PlaybackStats(
            mode = mode,
            modeRating = modeRating,
            reasons = reasons,
            groups = listOf(
                StatsGroup(getString(R.string.stats_group_video), picture),
                StatsGroup(getString(R.string.stats_group_audio), sound),
                StatsGroup(getString(R.string.stats_group_network), network),
            ),
            summary = summary,
            history = history.snapshot(stalls.times, now),
        )
    }

    /** A sentence for a reason the server gives for not playing the file as it is. */
    private fun reasonText(code: String): String = when (code) {
        "forced_by_client" -> getString(R.string.reason_forced_by_client)
        "container_not_supported" -> getString(R.string.reason_container)
        "video_codec_not_supported" -> getString(R.string.reason_video_codec)
        "video_bit_depth_not_supported" -> getString(R.string.reason_bit_depth)
        "video_profile_not_supported" -> getString(R.string.reason_video_profile)
        "hdr_not_supported" -> getString(R.string.reason_hdr)
        "interlaced_not_supported" -> getString(R.string.reason_interlaced)
        "resolution_above_requested" -> getString(R.string.reason_resolution)
        "bitrate_above_limit" -> getString(R.string.reason_bitrate)
        "audio_codec_not_supported" -> getString(R.string.reason_audio_codec)
        "audio_channels_not_supported" -> getString(R.string.reason_audio_channels)
        "audio_track_not_first" -> getString(R.string.reason_audio_track)
        "downmix_requested" -> getString(R.string.reason_downmix)
        "subtitle_burn_in" -> getString(R.string.reason_burn_in)
        "subtitle_needs_hls" -> getString(R.string.reason_subtitle_hls)
        "no_keyframe_index" -> getString(R.string.reason_keyframes)
        "remux_disabled" -> getString(R.string.reason_remux_disabled)
        else -> code
    }

    /** Fills the controls for a started session; the episode line and the next episode come after it. */
    private fun showSession(response: StartResponse) {
        ui.knownDuration = ((response.durationSeconds ?: 0.0) * 1000).toLong()
        ui.qualities = Quality.offered(response.sourceHeight)
        ui.quality = quality
        val current = audioIndex ?: response.selectedAudioStreamIndex ?: response.audioTracks.firstOrNull { it.isDefault }?.index
        ui.audio = response.audioTracks.map { track ->
            TrackOption(
                trackName(this, track.language, track.title, forced = false),
                audioDetail(track.codec, track.channels),
                track.index == current,
            ) { changeAudio(track.index, current) }
        }
        ui.trickplay.load(response.itemId)
        if (shownItem == response.itemId) return
        shownItem = response.itemId
        ui.title = response.title
        ui.subtitle = null
        ui.onNext = null
        next = null
        lifecycleScope.launch {
            val item = runCatching { app.api.mediaItem(response.itemId) }.getOrNull() ?: return@launch
            if (shownItem != response.itemId) return@launch
            if (item.title.isNotBlank()) ui.title = item.title
            ui.subtitle = episodeLabel(item.season, item.episode) ?: item.year?.toString()
            // A room plays one film or episode.
            if (together != null) return@launch
            // Episodes can come back without season and episode numbers: ask the server anyway
            // (a film gives no next episode).
            val following = runCatching { app.api.nextEpisode(response.itemId) }.getOrNull() ?: return@launch
            if (shownItem != response.itemId) return@launch
            next = following
            ui.onNext = { playNext(following) }
        }
    }

    private fun episodeLabel(season: Int?, episode: Int?): String? =
        if (season != null && episode != null) getString(R.string.episode_short, season, episode) else null

    private fun play(response: StartResponse) {
        shown = false
        val url = app.api.absolute(response.streamUrl) ?: return fail()
        val subtitles = response.subtitleTracks
            .filter { it.external && !it.url.isNullOrBlank() }
            .mapNotNull { track ->
                val subUrl = app.api.absolute(track.url!!) ?: return@mapNotNull null
                MediaItem.SubtitleConfiguration.Builder(subUrl.toUri())
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(track.language)
                    .setLabel(track.title ?: track.language)
                    .setSelectionFlags(
                        (if (track.id == response.selectedSubtitle) C.SELECTION_FLAG_DEFAULT else 0) or
                            (if (track.forced) C.SELECTION_FLAG_FORCED else 0),
                    )
                    .build()
            }
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaId(response.itemId)
            .apply { if (response.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(subtitles)
            .build()

        val exo = player ?: ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(app.http).setTransferListener(sizes)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
            .also { created ->
                player = created
                ui.attach(created)
                created.addListener(listener)
                created.addAnalyticsListener(analytics)
            }
        if (resetTracks) {
            applyPlaybackPrefs(exo, response)
            resetTracks = false
        }
        lastSession = response
        // First: a player that is already there says at once that it is buffering.
        stalls.expectBuffering(android.os.SystemClock.elapsedRealtime())
        exo.setMediaItem(item, (response.positionSeconds * 1000).toLong().coerceAtLeast(0))
        exo.prepare()
        exo.playWhenReady = together?.follower?.opening() ?: true
        lastPosition = (response.positionSeconds * 1000).toLong()
        startHeartbeat()
        watchStalls()
    }

    /** Reads the file's size from the first answer of a stream played as it is. */
    private val sizes = object : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
            val playing = lastSession?.takeIf { !it.hls }?.streamUrl ?: return
            if (streamBytes?.first == playing || dataSpec.uri.toString() != app.api.absolute(playing)) return
            val range = source.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }?.value?.firstOrNull()
            totalFromRange(range)?.let { streamBytes = playing to it }
        }

        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) = Unit

        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }

    private val analytics = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            this@PlayerActivity.decoderName = decoderName
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            bandwidth = bitrateEstimate
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = player ?: return
            if (p.playbackState == Player.STATE_READY) report(if (isPlaying) "play" else "pause")
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            together?.follower?.playingChanged(playWhenReady)
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                stalls.expectBuffering(android.os.SystemClock.elapsedRealtime())
                lastPosition = new.positionMs
                report("seek")
                together?.follower?.moved(new.positionMs / 1000.0)
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            onBuffering(state == Player.STATE_BUFFERING)
            if (state == Player.STATE_READY) {
                shown = true
                deadStarts = 0
                together?.follower?.ready()
            }
            if (state == Player.STATE_ENDED) onEnded()
        }

        // A stream from the server that breaks is brought back, not given up.
        override fun onPlayerError(error: PlaybackException) {
            // An error from the old player while a replacement session starts is stale.
            if (session == null) return
            if (isPermanentDecoderFailure(error.errorCode)) {
                failDecoder()
            } else {
                if (!shown) deadStarts++
                if (givesNoPicture(deadStarts, quality)) playOriginal()
                beginReconnect()
            }
        }
    }

    /** Ends a server session that never played (replaced before the first frame), keeping its position. */
    private fun stopUnplayed(s: StartResponse) {
        val progress = PlaybackProgress(
            sessionId = s.sessionId,
            positionSeconds = s.positionSeconds,
            durationSeconds = s.durationSeconds ?: 0.0,
            paused = true,
            event = "stop",
        )
        app.appScope.launch { runCatching { app.api.reportProgress(progress) } }
    }

    /** Audio and subtitle choice of a new video; kept across restarts. */
    private fun applyPlaybackPrefs(exo: ExoPlayer, response: StartResponse) {
        val pick = subtitlePick
        // A pick on the details page wins over the remembered one: its track is the server's
        // selected one (flagged default), so only the default track is taken.
        val picked = pick?.takeIf { it.isNotEmpty() }?.let { id -> response.subtitleTracks.firstOrNull { it.id == id } }
        val language = if (pick != null) picked?.language.orEmpty() else app.playback.value.value.subtitleLanguage
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, if (picked != null) false else language == "")
            // None: the file's default track.
            .setPreferredTextLanguages(*listOfNotNull(language?.takeIf { it.isNotEmpty() }).toTypedArray())
            .setPreferredAudioLanguages(*PlaybackPrefs.AUDIO_LANGUAGES.toTypedArray())
            .build()
    }

    /** Sends one progress report; the answer sets the heartbeat interval. */
    private fun report(event: String, onDone: (() -> Unit)? = null) {
        val s = session ?: return
        val p = player ?: return
        val progress = PlaybackProgress(
            sessionId = s.sessionId,
            positionSeconds = p.currentPosition / 1000.0,
            durationSeconds = p.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0) ?: (s.durationSeconds ?: 0.0),
            paused = !p.isPlaying,
            event = event,
        )
        // Final reports run in the app scope so they finish after the screen closes.
        app.appScope.launch {
            runCatching { app.api.reportProgress(progress) }.onSuccess { ack ->
                heartbeatSeconds = when (ack.nextReportSeconds) {
                    0 -> DEFAULT_HEARTBEAT
                    else -> ack.nextReportSeconds.coerceIn(5, 60)
                }
            }.onFailure { error ->
                // The server ended this session (it restarted, or the item was removed). Ask for
                // a new one; when the item is gone, that answer closes the player.
                if (event == "heartbeat" && (error as? ApiException)?.status == 404) {
                    lifecycleScope.launch { if (session?.sessionId == s.sessionId) beginReconnect() }
                }
            }
            onDone?.let { lifecycleScope.launch { it() } }
        }
    }

    private fun startHeartbeat() {
        heartbeat?.cancel()
        heartbeat = lifecycleScope.launch {
            while (isActive) {
                delay(heartbeatSeconds * 1000L)
                if (player?.isPlaying == true) report("heartbeat")
            }
        }
    }

    /** End of the video: report `ended`, then offer the next episode when there is one. */
    private fun onEnded() {
        val ended = session ?: return
        // Ended long before the end: the connection broke, the film did not end.
        if (endedEarly(lastPosition, ended.durationSeconds, player?.duration)) return beginReconnect()
        report("ended")
        session = null
        heartbeat?.cancel()
        if (together != null) return finish()
        lifecycleScope.launch {
            val following = next ?: runCatching { app.api.nextEpisode(ended.itemId) }.getOrNull()
            if (following == null || isFinishing) return@launch finish()
            countDownTo(following)
        }
    }

    /**
     * Web "Next episode" card: plays the next episode after 10 s unless dismissed. After
     * three episodes in a row that nobody touched, it waits for Play.
     */
    private fun countDownTo(following: NextEpisode) {
        countdown?.cancel()
        ui.onNext = { playNext(following) }
        val card = NextCard(
            episodeLabel(following.season, following.episode),
            following.title,
            app.api.absolute(following.backdropUrl),
            secondsLeft = null,
        )
        ui.nextCard = card
        if (autoAdvances >= AUTO_ADVANCE_LIMIT) return
        countdown = lifecycleScope.launch {
            for (left in NEXT_UP_SECONDS downTo 1) {
                ui.nextCard = card.copy(secondsLeft = left)
                delay(1000)
            }
            autoAdvances++
            playNext(following)
        }
    }

    private fun playNext(following: NextEpisode) {
        countdown?.cancel()
        ui.nextCard = null
        heartbeat?.cancel()
        // Skipped before its end: the server keeps the place.
        if (session != null) report("stop")
        session = null
        player?.stop()
        audioIndex = null
        subtitlePick = null
        resetTracks = true
        if (originalOnly) {
            originalOnly = false
            quality = chosenQuality
        }
        deadStarts = 0
        start(following.id, startOver = false)
    }

    private fun dismissNext() {
        countdown?.cancel()
        ui.nextCard = null
        ui.show()
    }

    private fun changeAudio(index: Int, current: Int?) {
        if (index == current) return
        audioIndex = index
        restart()
    }

    private fun changeQuality(chosen: Quality) {
        // Also when it plays already, because the app went to it by itself:
        // the pick is what the next videos start with.
        chosenQuality = chosen
        qualityLocked = true
        originalOnly = false
        Quality.save(this, chosen)
        if (chosen == quality) return
        quality = chosen
        deadStarts = 0
        ui.quality = chosen
        restart()
    }

    /** A new server session at the same position (another audio stream or quality). */
    private fun restart() {
        val s = session ?: return
        val position = (player?.currentPosition ?: 0L) / 1000.0
        heartbeat?.cancel()
        report("stop")
        session = null
        stalls.clear()
        player?.stop()
        start(s.itemId, startOver = false, startAt = position)
    }

    private fun failDecoder() {
        if (isFinishing || isDestroyed || finished) return
        Toast.makeText(this, R.string.player_decoder_failed, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun fail(error: Throwable? = null) {
        if (isFinishing) return
        // A reason the viewer can act on (no network, WireGuard, busy server) beats "could not play".
        val text = error?.let { errorMessage(it) }?.takeIf { it != R.string.error_generic } ?: R.string.player_failed
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        finish()
    }

    // Activity.dispatchKeyEvent is public platform API; androidx.core's ComponentActivity
    // marks its own override @RestrictTo, which makes lint report a false RestrictedApi error.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = ui.onKey(event) || super.dispatchKeyEvent(event)

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        ui.inPictureInPicture = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Phones: keep the video in a small window when the user goes home.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            !Capabilities.isTv(this) && player?.isPlaying == true
        ) {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    override fun onStop() {
        super.onStop()
        // Pausing below is for this screen only, not for the others in the room.
        together?.follower?.away()
        // Leaving the screen (not PiP): pause and save the position.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode) player?.pause()
        if (isFinishing) release()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        if (finished) return
        finished = true
        // A download of this video starts offline play from the place reached here.
        app.appScope.launch {
            delay(3000)
            app.offline.sync()
        }
        heartbeat?.cancel()
        stallWatch?.cancel()
        reconnect?.cancel()
        // Final `stop` ends the server session (and stops an HLS transcode).
        if (session != null) report("stop")
        session = null
        ui.detach()
        player?.removeListener(listener)
        player?.release()
        player = null
    }

    companion object {
        private const val EXTRA_ITEM_ID = "item_id"
        private const val EXTRA_START_OVER = "start_over"
        private const val DEFAULT_HEARTBEAT = 15

        /** Waits between attempts to get a broken stream back (seconds); about 5 minutes in all. */
        private val RECONNECT_DELAYS = longArrayOf(1, 2, 4, 8, 15, 30)
        private const val RECONNECT_ATTEMPTS = 14

        /** Stalls this close together lower the quality; so does one long stall. */
        private const val STALLS_TO_LOWER = 3
        private const val STALL_WINDOW_MS = 120_000L
        private const val LONG_STALL_MS = 8_000L

        /** Buffering this long counts as a lost connection. */
        private const val DEAD_STALL_MS = 30_000L

        /** Buffering just after a start or seek is expected. */
        private const val SETTLE_MS = 4_000L

        /** Episodes in a row the countdown may start with nobody touching anything. */
        private const val AUTO_ADVANCE_LIMIT = 3
        private var autoAdvances = 0

        private const val EXTRA_START_AT = "start_at"
        private const val EXTRA_AUDIO = "audio"
        private const val EXTRA_SUBTITLE = "subtitle"
        private const val EXTRA_ROOM = "room"

        /** [audio] and [subtitle] come from the details page's picker ("" = subtitles off). */
        fun intent(
            context: Context,
            itemId: String,
            startOver: Boolean,
            startAt: Double? = null,
            audio: Int? = null,
            subtitle: String? = null,
            /** The code of the room to watch in. */
            room: String? = null,
        ): Intent =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_ITEM_ID, itemId)
                .putExtra(EXTRA_START_OVER, startOver)
                .apply {
                    if (startAt != null) putExtra(EXTRA_START_AT, startAt)
                    if (audio != null) putExtra(EXTRA_AUDIO, audio)
                    if (subtitle != null) putExtra(EXTRA_SUBTITLE, subtitle)
                    if (room != null) putExtra(EXTRA_ROOM, room)
                }
    }
}

// A truncated or interrupted HLS playlist can report a shorter duration than
// the movie itself. Prefer the server's duration when it is available.
internal fun endedEarly(positionMs: Long, serverSeconds: Double?, playerDurationMs: Long?): Boolean {
    val expected = serverSeconds?.takeIf { it.isFinite() && it > 0 }
        ?.let { (it * 1000).toLong() }?.takeIf { it > 0 }
        ?: playerDurationMs?.takeIf { it > 0 } ?: return false
    return expected > 30_000L && positionMs.coerceAtLeast(0L) < expected - 30_000L
}

// Reopening the exact same stream does not fix a decoder that cannot handle
// its format. Network and reclaimed codec resources can still recover.
internal fun isPermanentDecoderFailure(code: Int): Boolean = when (code) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> true
    else -> false
}
