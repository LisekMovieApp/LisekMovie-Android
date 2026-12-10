package com.lisekmovie.android.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/**
 * The page of the text reader: a WebView that shows one chapter at a time, scrolled
 * vertically. Left and right (remote, keyboard, or a tap at the side) turn a screen;
 * past the end or the start they ask for the next or previous chapter. A tap in the
 * middle, OK or Menu show the reader's controls.
 */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class BookView(
    context: Context,
    javaScript: Boolean,
) : WebView(context) {
    /** Next screen (true) or previous; returns false when there is no next chapter. */
    var onTurn: (forward: Boolean) -> Unit = {}
    var onMenu: () -> Unit = {}

    /** Called after the user scrolled (to save the place). */
    var onMoved: () -> Unit = {}

    /** Serves a request inside the book, or null for anything else (blocked). */
    var serve: (WebResourceRequest) -> WebResourceResponse? = { null }

    /** A link inside the book was followed: its URL. */
    var onLink: (String) -> Unit = {}
    var onLoaded: () -> Unit = {}

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                when {
                    e.x < width / 4f -> turn(false)
                    e.x > width * 3 / 4f -> turn(true)
                    else -> onMenu()
                }
                return true
            }
        },
    )

    init {
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        isFocusableInTouchMode = true
        isVerticalScrollBarEnabled = true
        settings.apply {
            javaScriptEnabled = javaScript
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            domStorageEnabled = false
            builtInZoomControls = false
            loadWithOverviewMode = false
            useWideViewPort = false
            textZoom = 100
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.scheme == "data") null else serve(request) ?: blocked()

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host != HOST) return true
                onLink(request.url.toString())
                return false
            }

            override fun onPageFinished(view: WebView, url: String) = onLoaded()
        }
        setOnScrollChangeListener { _, _, _, _, _ -> onMoved() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        return super.onTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) turn(true)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (down) turn(false)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> {
                if (down) scrollBy(0, (if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1) * height / 5)
                clampScroll()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_UP) onMenu()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun clampScroll() {
        val max = (computeVerticalScrollRange() - height).coerceAtLeast(0)
        if (scrollY > max) scrollTo(0, max)
        if (scrollY < 0) scrollTo(0, 0)
    }

    /** A screen down or up; at the end of the chapter, the next or previous one. */
    fun turn(forward: Boolean) {
        val step = (height * 0.9f).toInt()
        val max = (computeVerticalScrollRange() - height).coerceAtLeast(0)
        when {
            forward && scrollY < max - 2 -> scrollTo(0, (scrollY + step).coerceAtMost(max))
            !forward && scrollY > 2 -> scrollTo(0, (scrollY - step).coerceAtLeast(0))
            else -> onTurn(forward)
        }
    }

    /** How far down the chapter, 0..1. */
    fun inside(): Float {
        val range = computeVerticalScrollRange() - height
        return if (range <= 0) 0f else (scrollY.toFloat() / range).coerceIn(0f, 1f)
    }

    /** Scrolls to [fraction] of the chapter once it is laid out (and again after pictures load). */
    fun scrollToInside(fraction: Float) {
        val go = {
            val range = (computeVerticalScrollRange() - height).coerceAtLeast(0)
            scrollTo(0, (range * fraction.coerceIn(0f, 1f)).toInt())
        }
        postDelayed(go, 120)
        postDelayed(go, 600)
    }

    companion object {
        /** The made-up host the book's files are served under. */
        const val HOST = "book.lisek"
        const val BASE = "https://$HOST/"

        private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
}
