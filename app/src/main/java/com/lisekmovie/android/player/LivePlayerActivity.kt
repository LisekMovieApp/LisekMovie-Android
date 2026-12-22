package com.lisekmovie.android.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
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
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.remote.VideoScreen
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.LiveChannel
import com.lisekmovie.android.data.LiveSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Live TV player (web `/livetv/watch`): one channel's HLS stream with its
 * name and the programme on air. Up/Down (or the remote's channel keys)
 * switch to the previous or next channel of the list it was opened from.
 * Leaving ends the server session, so an unwatched stream stops.
 */
@OptIn(UnstableApi::class)
class LivePlayerActivity : ComponentActivity(), VideoScreen {
    override val videoPlayer: Player? get() = player

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    private val app get() = application as LisekApp
    private lateinit var playerView: PlayerView
    private lateinit var banner: LinearLayout
    private lateinit var bannerName: TextView
    private lateinit var bannerNow: TextView
    private var player: ExoPlayer? = null
    private var channels: List<LiveChannel> = emptyList()
    private var position = 0
    private var session: Pair<LiveSession, Boolean>? = null
    private var tuneJob: Job? = null
    private var bannerJob: Job? = null
    /** An IPTV channel the device cannot decode is retried once with the server transcoding. */
    private var transcodeTried = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A video takes over from the music player (desktop does the same).
        app.audio.pause()
        app.book.pause()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        channels = runCatching {
            json.decodeFromString(ListSerializer(LiveChannel.serializer()), intent.getStringExtra(EXTRA_CHANNELS).orEmpty())
        }.getOrDefault(emptyList())
        position = intent.getIntExtra(EXTRA_POSITION, 0).coerceIn(0, (channels.size - 1).coerceAtLeast(0))
        if (channels.isEmpty()) return finish()

        playerView = PlayerView(this).apply {
            keepScreenOn = true
            setShowNextButton(false)
            setShowPreviousButton(false)
            setShowFastForwardButton(false)
            setShowRewindButton(false)
            setShowSubtitleButton(true)
        }
        bannerName = text(20f, Color.WHITE, bold = true)
        bannerNow = text(14f, 0xFFD0D0D0.toInt())
        banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xD9141414.toInt())
            }
            setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(text(12f, Color.parseColor("#E8B04A"), bold = true).apply { setText(R.string.live_badge) })
            addView(bannerName)
            addView(bannerNow)
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(playerView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(
                    banner,
                    FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(32), dp(28), dp(32), dp(28)) },
                )
            },
        )
        tune()
    }

    private fun tune() {
        val channel = channels[position]
        transcodeTried = false
        showBanner(channel, tuning = true)
        start(channel, transcode = false)
    }

    private fun start(channel: LiveChannel, transcode: Boolean) {
        tuneJob?.cancel()
        tuneJob = lifecycleScope.launch {
            stopSession()
            val started = try {
                app.api.playLive(channel, transcode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
                return@launch
            }
            session = started to channel.own
            play(started)
            showBanner(channel, tuning = false)
        }
    }

    private fun play(started: LiveSession) {
        val url = app.api.absolute(started.streamUrl) ?: return fail(null)
        val exo = player ?: ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(app.http)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also { created ->
                player = created
                playerView.player = created
                created.addListener(listener)
            }
        exo.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
        exo.prepare()
        exo.playWhenReady = true
    }

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            val channel = channels[position]
            // The web player's "compatibility mode": the server re-encodes the IPTV stream.
            if (!channel.own && !transcodeTried) {
                transcodeTried = true
                start(channel, transcode = true)
            } else {
                fail(null)
            }
        }
    }

    private fun fail(error: Exception?) {
        if (isFinishing) return
        val message = when ((error as? ApiException)?.code) {
            "live_capacity_reached", "tv_capacity_reached" -> R.string.live_capacity
            "live_stream_unavailable", "tv_stream_unavailable" -> R.string.live_unavailable
            "channel_not_found" -> R.string.live_not_found
            else -> R.string.live_failed
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        if (channels.size <= 1) finish()
    }

    private fun showBanner(channel: LiveChannel, tuning: Boolean) {
        bannerName.text = listOfNotNull(channel.number?.takeIf { it.isNotBlank() }, channel.name).joinToString("  ")
        bannerNow.text = when {
            tuning -> getString(R.string.live_tuning, channel.name)
            channel.now != null -> getString(R.string.live_now) + ": " + channel.now.title
            else -> getString(R.string.live_no_guide)
        }
        banner.visibility = View.VISIBLE
        bannerJob?.cancel()
        if (!tuning) {
            bannerJob = lifecycleScope.launch {
                delay(5000)
                banner.visibility = View.GONE
            }
        }
    }

    private fun switchChannel(step: Int) {
        if (channels.size < 2) return
        position = (position + step).mod(channels.size)
        tune()
    }

    // Activity.dispatchKeyEvent is public platform API (see PlayerActivity).
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> 1
            KeyEvent.KEYCODE_CHANNEL_DOWN -> -1
            // Up/Down zap while the controls are hidden, as on a TV set.
            KeyEvent.KEYCODE_DPAD_UP -> if (!playerView.isControllerFullyVisible) -1 else 0
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!playerView.isControllerFullyVisible) 1 else 0
            else -> 0
        }
        if (step != 0) {
            if (event.action == KeyEvent.ACTION_DOWN) switchChannel(step)
            return true
        }
        if (event.keyCode != KeyEvent.KEYCODE_BACK && playerView.dispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun stopSession() {
        val (started, own) = session ?: return
        session = null
        // App scope: the stop is sent even when the screen is closing.
        app.appScope.launch { app.api.stopLive(started.sessionId, own) }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
        if (isFinishing) release()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        tuneJob?.cancel()
        stopSession()
        player?.removeListener(listener)
        player?.release()
        player = null
    }

    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    companion object {
        private const val EXTRA_CHANNELS = "channels"
        private const val EXTRA_POSITION = "position"
        private val json = Json { ignoreUnknownKeys = true }

        fun intent(context: Context, channels: List<LiveChannel>, position: Int): Intent =
            Intent(context, LivePlayerActivity::class.java)
                .putExtra(EXTRA_CHANNELS, json.encodeToString(ListSerializer(LiveChannel.serializer()), channels))
                .putExtra(EXTRA_POSITION, position)
    }
}
