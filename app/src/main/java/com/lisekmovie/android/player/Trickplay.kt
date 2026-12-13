package com.lisekmovie.android.player

import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.LifecycleCoroutineScope
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.data.TrickplayManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Thumbnails over the seek bar from the server's trickplay sprite sheets (web
 * `Seekbar`). Each sheet is kept as JPEG bytes and only the one tile shown is
 * decoded, so a long film costs a few hundred KB per sheet, not whole bitmaps.
 */
class Trickplay(private val app: LisekApp, private val scope: LifecycleCoroutineScope) {
    private var manifest: TrickplayManifest? = null
    private var itemId: String? = null

    /** Compose reads it: a sheet that arrives while seeking shows its frame at once. */
    private val decoders = mutableStateMapOf<Int, BitmapRegionDecoder>()
    private val loading = HashSet<Int>()
    private var loadJob: Job? = null
    private var shown: Pair<TrickplayManifest.Tile, Bitmap>? = null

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
        decoders.values.forEach { it.recycle() }
        decoders.clear()
        loading.clear()
        shown = null
        manifest = null
        itemId = null
    }

    /** The frame at [seconds]; null without previews or before its sheet is here. */
    fun frame(seconds: Double): Bitmap? {
        val tile = manifest?.tileAt(seconds) ?: return null
        shown?.let { (last, bitmap) -> if (last == tile) return bitmap }
        val decoder = decoders[tile.sheet] ?: return null
        val bitmap = runCatching {
            decoder.decodeRegion(Rect(tile.x, tile.y, tile.x + tile.width, tile.y + tile.height), null)
        }.getOrNull() ?: return null
        shown = tile to bitmap
        return bitmap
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
}
