package com.lisekmovie.android.player

/**
 * Stalls: when recent ones began and the one going on. Times are in ms of one clock.
 * Buffering after a start or a seek, until the first picture, is expected: it is timed
 * (a stream that never comes is a lost connection) but not counted as a stall.
 */
internal class StallTracker(private val windowMs: Long, private val settleMs: Long) {
    private val began = ArrayDeque<Long>()
    private var settledFrom = 0L
    private var settling = false

    /** When the buffering going on began; null while it plays. */
    var since: Long? = null
        private set

    /** Start times of counted stalls. */
    val times: Collection<Long> get() = began

    /** A stream started, or the viewer went to another place in it. */
    fun expectBuffering(now: Long) {
        settledFrom = now
        settling = true
        since = null
    }

    /** The picture is there again. */
    fun ready() {
        settling = false
        since = null
    }

    fun buffering(now: Long) {
        if (since != null || now - settledFrom < settleMs) return
        since = now
        if (!settling) began.addLast(now)
    }

    /** How long the picture has been gone in the middle of playing; 0 while a start or a seek still loads. */
    fun lasting(now: Long): Long = since?.takeUnless { settling }?.let { now - it } ?: 0L

    fun paused() {
        since = null
    }

    fun clear() {
        since = null
        began.clear()
    }

    /** How many began within the window. */
    fun recent(now: Long): Int {
        while (began.isNotEmpty() && now - began.first() > windowMs) began.removeFirst()
        return began.size
    }
}
