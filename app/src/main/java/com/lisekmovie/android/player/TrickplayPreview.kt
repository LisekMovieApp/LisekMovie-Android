package com.lisekmovie.android.player

import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.LifecycleCoroutineScope
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.data.TrickplayManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Thumbnails over the seek bar from the server's trickplay sprite sheets (web
 * `Seekbar`). Each sheet is kept as JPEG bytes and only the one tile shown is
 * decoded, so a long film costs a few hundred KB per sheet, not whole bitmaps.
 */
class TrickplayPreview(
    private val app: LisekApp,
    private val root: FrameLayout,
    private val scope: LifecycleCoroutineScope,
) {
    private val context = root.context
    private var manifest: TrickplayManifest? = null
    private var itemId: String? = null
    private val decoders = HashMap<Int, BitmapRegionDecoder>()
    private val loading = HashSet<Int>()
    private var loadJob: Job? = null
    private var hideJob: Job? = null

    private val view = ImageView(context).apply {
        visibility = View.GONE
        scaleType = ImageView.ScaleType.FIT_XY
        background = GradientDrawable().apply {
            setColor(Color.BLACK)
            setStroke(dp(2), Color.WHITE)
            cornerRadius = dp(6).toFloat()
        }
        val pad = dp(2)
        setPadding(pad, pad, pad, pad)
        clipToOutline = true
        elevation = dp(8).toFloat()
    }

    init {
        root.addView(view, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.START))
    }

    /** Loads the manifest of [id] (once per video) and starts fetching its sheets. */
    fun load(id: String) {
        if (id == itemId) return
        clear()
        itemId = id
        loadJob = scope.launch {
            val m = runCatching { app.api.trickplay(id) }.getOrNull() ?: return@launch
            if (itemId != id) return@launch
            manifest = m
            // Sheets in order: the start of the film is the most likely place to scrub first.
            m.sheets.indices.forEach { fetch(it) }
        }
    }

    fun clear() {
        loadJob?.cancel()
        hideJob?.cancel()
        hide()
        decoders.values.forEach { it.recycle() }
        decoders.clear()
        loading.clear()
        manifest = null
        itemId = null
    }

    /** Shows the thumbnail of [seconds] over [bar] at [fraction] of its width. */
    fun show(seconds: Double, fraction: Float, bar: View) {
        hideJob?.cancel()
        val m = manifest ?: return
        val tile = m.tileAt(seconds) ?: return hide()
        val decoder = decoders[tile.sheet]
        if (decoder == null) {
            fetch(tile.sheet)
            return
        }
        val bitmap = runCatching {
            decoder.decodeRegion(Rect(tile.x, tile.y, tile.x + tile.width, tile.y + tile.height), null)
        }.getOrNull() ?: return
        view.setImageBitmap(bitmap)
        place(fraction, bar, tile.width, tile.height)
        view.visibility = View.VISIBLE
    }

    /** [show], then hides itself after a moment (seeking with the remote). */
    fun flash(seconds: Double, fraction: Float, bar: View) {
        show(seconds, fraction, bar)
        hideJob = scope.launch {
            delay(FLASH_MS)
            hide()
        }
    }

    fun hide() {
        view.visibility = View.GONE
    }

    private fun place(fraction: Float, bar: View, tileWidth: Int, tileHeight: Int) {
        val width = dp(if (isTv()) 260 else 180)
        val height = (width.toFloat() * tileHeight / tileWidth.coerceAtLeast(1)).toInt()
        val barAt = IntArray(2).also(bar::getLocationInWindow)
        val rootAt = IntArray(2).also(root::getLocationInWindow)
        val center = barAt[0] - rootAt[0] + fraction.coerceIn(0f, 1f) * bar.width
        val margin = dp(8)
        val left = (center - width / 2f).toInt().coerceIn(margin, (root.width - width - margin).coerceAtLeast(margin))
        // The controls slide in and out: measure from where the bar rests, not where it is mid-animation.
        var moved = 0f
        var v: View? = bar
        while (v != null && v !== root) {
            moved += v.translationY
            v = v.parent as? View
        }
        val top = (barAt[1] - rootAt[1] - moved.toInt() - height - dp(12)).coerceAtLeast(margin)
        view.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.START).apply {
            leftMargin = left
            topMargin = top
        }
    }

    private fun fetch(sheet: Int) {
        val m = manifest ?: return
        val id = itemId
        if (sheet in decoders || !loading.add(sheet)) return
        val url = m.sheets.getOrNull(sheet)?.let(app.api::absolute) ?: return
        scope.launch {
            val decoder = withContext(Dispatchers.IO) {
                runCatching {
                    app.mediaHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
                        val bytes = r.body?.bytes()?.takeIf { r.isSuccessful } ?: return@use null
                        newDecoder(bytes)
                    }
                }.getOrNull()
            }
            if (itemId != id) {
                decoder?.recycle()
                return@launch
            }
            loading.remove(sheet)
            if (decoder != null) decoders[sheet] = decoder
        }
    }

    @Suppress("DEPRECATION")
    private fun newDecoder(bytes: ByteArray): BitmapRegionDecoder? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size)
        } else {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }

    private fun isTv() = Capabilities.isTv(context)

    private fun dp(value: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()

    private companion object {
        const val FLASH_MS = 1500L
    }
}
