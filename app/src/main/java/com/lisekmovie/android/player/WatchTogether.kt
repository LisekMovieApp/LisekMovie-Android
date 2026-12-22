package com.lisekmovie.android.player

import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.RoomAction
import com.lisekmovie.android.data.RoomEvent
import com.lisekmovie.android.data.RoomRefusal
import com.lisekmovie.android.data.RoomSocket
import com.lisekmovie.android.data.Together
import kotlinx.coroutines.launch

/**
 * The video screen's seat in a room: it is there while the screen is visible, the
 * [follower] moves the player, and the controls show the room and who did what.
 */
class WatchTogether(
    private val activity: ComponentActivity,
    private val app: LisekApp,
    private val ui: PlayerUi,
    private val code: String,
    player: () -> Player?,
) {
    private val socket = RoomSocket(app.http, { app.session.value }, { app.api.me() }, code)
    private var members: List<String>? = null
    private var refused = false

    val follower = RoomFollower(
        player = object : FollowingPlayer {
            override val open: Boolean
                get() = player()?.playbackState.let { it == Player.STATE_READY || it == Player.STATE_BUFFERING }
            override val playing: Boolean get() = player()?.playWhenReady == true
            override val position: Double get() = (player()?.currentPosition ?: 0L) / 1000.0
            override val duration: Double? get() = player()?.duration?.takeIf { it > 0 }?.let { it / 1000.0 }
            override fun seek(to: Double) {
                player()?.seekTo((to * 1000).toLong())
            }

            override fun play(on: Boolean) {
                player()?.playWhenReady = on
            }
        },
        tell = socket::did,
        clock = SystemClock::elapsedRealtime,
    )

    init {
        show()
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (!refused) socket.stay(::hear)
            }
        }
    }

    private fun hear(event: RoomEvent) {
        when (event) {
            is RoomEvent.Joined -> {
                members = Together.names(event.room)
                follower.be(event.room.playing, event.room.position, commanded = true)
            }
            is RoomEvent.Members -> members = event.names
            is RoomEvent.State -> follower.be(event.playing, event.position, commanded = false)
            is RoomEvent.Did -> {
                follower.did(event.action, event.position)
                val text = when (event.action) {
                    RoomAction.Play -> R.string.together_played
                    RoomAction.Pause -> R.string.together_paused
                    RoomAction.Seek -> R.string.together_moved
                }
                ui.showNotice(activity.getString(text, event.by))
            }
            RoomEvent.Lost -> members = null
            is RoomEvent.Refused -> {
                members = null
                refused = true
                follower.alone()
                show(refusalText(event.why))
                return
            }
        }
        show()
    }

    private fun show(@StringRes failure: Int? = null) {
        ui.room = RoomBadge(
            label = when {
                failure != null -> activity.getString(failure)
                members == null -> activity.getString(R.string.together_connecting)
                else -> activity.getString(R.string.together_room, code)
            },
            members = members,
            failed = failure != null,
            onCopy = if (failure == null) ::copyLink else null,
        )
    }

    private fun copyLink() {
        val link = app.api.absolute(Together.path(code)) ?: return
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.together_title), link))
        ui.showNotice(activity.getString(R.string.together_copied))
    }
}

@StringRes
internal fun refusalText(why: RoomRefusal): Int = when (why) {
    RoomRefusal.NotFound -> R.string.together_not_found
    RoomRefusal.Full -> R.string.together_full
    RoomRefusal.SignedOut -> R.string.together_sign_in
}
