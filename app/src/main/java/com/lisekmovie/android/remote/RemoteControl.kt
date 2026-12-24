package com.lisekmovie.android.remote

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.media3.common.Player
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.MainActivity
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.RemoteCommand
import com.lisekmovie.android.data.RemoteNotice
import com.lisekmovie.android.data.RemoteOutcome
import com.lisekmovie.android.data.RemoteSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A screen that plays a video. */
interface VideoScreen {
    /** The running player; null while there is none. */
    val videoPlayer: Player?
}

/**
 * Remote control from the administrator's panel: carries the commands out and shows the
 * administrator's messages over everything. Connected only while the app is on the screen,
 * so it costs no battery in the background. Everything here runs on the main thread.
 */
class RemoteControl(private val app: LisekApp) : Application.ActivityLifecycleCallbacks {
    /** A message on the screen; [resume]: the video was paused for it and goes on afterwards. */
    data class Shown(val notice: RemoteNotice, val resume: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val started = mutableListOf<Activity>()
    private val visible = MutableStateFlow(false)
    private val shownState = MutableStateFlow<Shown?>(null)
    private val homeState = MutableStateFlow(0)
    private val reloadState = MutableStateFlow(0)
    private var timer: Job? = null

    val shown: StateFlow<Shown?> get() = shownState

    /** Bumped to go to the start page. */
    val homeRequests: StateFlow<Int> get() = homeState

    /** Bumped to build the main screen again with fresh data. */
    val reloadRequests: StateFlow<Int> get() = reloadState

    fun start() {
        app.registerActivityLifecycleCallbacks(this)
        val socket = RemoteSocket(
            http = app.http,
            session = { app.session.value },
            hello = app.api::hello,
            checkSession = { app.api.me() },
            app = if (Capabilities.isTv(app)) "androidtv" else "android",
        )
        scope.launch {
            combine(app.session, visible) { session, visible -> session?.server?.id.takeIf { visible } }
                .distinctUntilChanged()
                .collectLatest { server ->
                    if (server == null) return@collectLatest
                    withContext(Dispatchers.IO) {
                        socket.listen { command -> withContext(Dispatchers.Main) { carryOut(command) } }
                    }
                }
        }
    }

    private fun video(): VideoScreen? =
        started.lastOrNull { it is VideoScreen && !it.isFinishing } as VideoScreen?

    /** The player of the open video when there is something to pause or seek in. */
    private fun videoPlayer(): Player? = video()?.videoPlayer?.takeIf {
        it.playbackState == Player.STATE_READY || it.playbackState == Player.STATE_BUFFERING
    }

    private fun carryOut(command: RemoteCommand): RemoteOutcome {
        Log.i(TAG, "remote command: ${command::class.simpleName}")
        return when (command) {
            RemoteCommand.Pause -> pause()
            RemoteCommand.Resume -> resume()
            is RemoteCommand.Seek -> seek(command.seconds)
            is RemoteCommand.Stop -> stop(command.note)
            is RemoteCommand.GotoHome -> goHome(command.note)
            is RemoteCommand.Message -> {
                show(command.notice)
                RemoteOutcome.Shown
            }
            RemoteCommand.Reload -> {
                app.refreshFileMarks()
                reloadState.value++
                RemoteOutcome.Reloading
            }
        }
    }

    private fun pause(): RemoteOutcome {
        val player = videoPlayer()
        val book = app.openBook
        val music = app.openMusic
        when {
            player != null -> player.pause()
            video() != null -> return RemoteOutcome.NothingPlaying
            book != null -> book.pause()
            music != null -> music.pause()
            else -> return RemoteOutcome.NothingPlaying
        }
        return RemoteOutcome.Paused
    }

    private fun resume(): RemoteOutcome {
        val player = videoPlayer()
        val book = app.openBook
        val music = app.openMusic
        when {
            player != null -> player.play()
            video() != null -> return RemoteOutcome.NothingPlaying
            book != null -> if (!book.state.value.playing) book.togglePause()
            music != null -> if (!music.state.value.playing) music.togglePause()
            else -> return RemoteOutcome.NothingPlaying
        }
        return RemoteOutcome.Playing
    }

    private fun seek(seconds: Int): RemoteOutcome {
        val player = videoPlayer()
        val book = app.openBook
        val music = app.openMusic
        val playing = when {
            player != null -> {
                // Live TV has nowhere to go.
                if (!player.isCurrentMediaItemSeekable) return RemoteOutcome.Failed
                val end = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                player.seekTo((player.currentPosition + seconds * 1000L).coerceIn(0L, end))
                player.playWhenReady
            }
            video() != null -> return RemoteOutcome.NothingPlaying
            book != null -> {
                book.skip(seconds.toDouble())
                book.state.value.playing
            }
            music != null -> {
                music.seekBy(seconds.toDouble())
                music.state.value.playing
            }
            else -> return RemoteOutcome.NothingPlaying
        }
        return if (playing) RemoteOutcome.Playing else RemoteOutcome.Paused
    }

    private fun stop(note: RemoteNotice?): RemoteOutcome {
        val video = video()
        val book = app.openBook
        val music = app.openMusic
        when {
            // The screen saves the place and ends the session on the server as it closes.
            video != null -> (video as Activity).finish()
            book != null -> book.close()
            music != null -> music.close()
            else -> return RemoteOutcome.NothingPlaying
        }
        note?.let(::show)
        return RemoteOutcome.Stopped
    }

    private fun goHome(note: RemoteNotice?): RemoteOutcome {
        val top = started.lastOrNull() ?: return RemoteOutcome.Failed
        app.openBook?.pause()
        app.openMusic?.pause()
        homeState.value++
        if (top !is MainActivity) {
            // Closes the player over the main screen, or opens the main screen if there is none.
            top.startActivity(
                Intent(top, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            if (!top.isFinishing) top.finish()
        }
        note?.let(::show)
        return RemoteOutcome.Home
    }

    // ---- messages --------------------------------------------------------------------------

    private fun show(notice: RemoteNotice) {
        // A message in place of another: the video still waits for the last.
        var resume = shownState.value?.resume == true
        if (notice.pauseVideo) {
            videoPlayer()?.takeIf { it.playWhenReady }?.let {
                it.pause()
                resume = true
            }
        }
        shownState.value = Shown(notice, resume)
        timer?.cancel()
        timer = if (notice.seconds == 0) {
            null
        } else {
            scope.launch {
                delay(notice.seconds * 1000L)
                closeNotice()
            }
        }
    }

    fun closeNotice() {
        val closed = shownState.value ?: return
        shownState.value = null
        timer?.cancel()
        // Not in the background: a video paused by leaving the app stays paused.
        if (closed.resume && visible.value) videoPlayer()?.play()
    }

    // ---- the screens -----------------------------------------------------------------------

    override fun onActivityStarted(activity: Activity) {
        started.remove(activity)
        started.add(activity)
        visible.value = true
        attachNotice(activity)
    }

    override fun onActivityStopped(activity: Activity) {
        started.remove(activity)
        if (started.isEmpty()) {
            // Not when one screen only makes room for another (rotation, language).
            scope.launch {
                delay(LEAVE_MS)
                if (started.isEmpty()) visible.value = false
            }
        }
    }

    /** Every screen can show the message: it opens as a window over whatever is there. */
    private fun attachNotice(activity: Activity) {
        if (activity !is ComponentActivity || activity.findViewById<ComposeView>(R.id.remote_notice) != null) return
        val host = ComposeView(activity).apply {
            id = R.id.remote_notice
            // Only a place for the window to come from: never a stop for the D-pad.
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isFocusable = false
            setContent { RemoteNoticeWindow(this@RemoteControl) }
        }
        activity.addContentView(host, ViewGroup.LayoutParams(0, 0))
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    private companion object {
        const val TAG = "RemoteControl"
        const val LEAVE_MS = 3000L
    }
}
