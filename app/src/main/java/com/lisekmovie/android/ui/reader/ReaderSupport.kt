package com.lisekmovie.android.ui.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.EbookFile
import java.io.File
import java.util.Locale

/** Look of the reader, kept on this device (web `lisek.reader.v1`). */
data class ReaderLook(val theme: ReaderTheme = ReaderTheme.Dark, val fontSize: Int = 100) {
    fun css(): String {
        val (bg, fg) = theme.colors
        return "html,body{background:$bg !important;color:$fg !important}" +
            "body{font-size:$fontSize% !important;line-height:1.6 !important;margin:0 auto !important;" +
            "padding:24px 6% 64px !important;max-width:46em;font-family:Georgia,'Noto Serif',serif;overflow-wrap:break-word}" +
            "body *{color:inherit !important;background-color:transparent !important}" +
            "img,svg,video{max-width:100% !important;height:auto !important}" +
            "a{color:#b8902e !important}pre{white-space:pre-wrap !important;font-family:inherit}"
    }

    companion object {
        private const val PREFS = "lisek_reader"
        const val MIN_SIZE = 70
        const val MAX_SIZE = 220

        fun load(context: Context): ReaderLook {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return ReaderLook(
                theme = ReaderTheme.entries.firstOrNull { it.name == p.getString("theme", null) } ?: ReaderTheme.Dark,
                fontSize = p.getInt("font_size", if (com.lisekmovie.android.data.Capabilities.isTv(context)) 130 else 100).coerceIn(MIN_SIZE, MAX_SIZE),
            )
        }

        fun save(context: Context, look: ReaderLook) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
                putString("theme", look.theme.name)
                putInt("font_size", look.fontSize)
            }
        }
    }
}

enum class ReaderTheme(val colors: Pair<String, String>) {
    Dark("#121212" to "#e6e6e6"),
    Sepia("#f4ecd8" to "#5b4636"),
    Light("#ffffff" to "#1a1a1a"),
}

/** Book files kept on this device: EPUBs for the reader, other files for the system viewer. */
object BookCache {
    private const val KEEP = 8

    fun epub(context: Context, fileId: String): File = File(context.cacheDir, "ebooks/epub/$fileId.epub")

    /** Under the folder the FileProvider shares (res/xml/update_paths.xml). */
    fun shared(context: Context, file: EbookFile): File {
        val name = file.name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(80).ifBlank { "book.${file.format}" }
        return File(context.cacheDir, "ebooks/share/${file.id.take(8)}-$name")
    }

    /** Keeps the newest few files of a folder. */
    fun trim(folder: File?) {
        val files = folder?.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return
        files.sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
    }
}

/** Downloads a book file and hands it to the system (PDF and formats the reader does not show). */
suspend fun openExternally(context: Context, app: LisekApp, file: EbookFile, path: String = file.downloadPath, mimeHint: String? = null) {
    val target = BookCache.shared(context, file)
    val type = try {
        val served = if (target.exists() && target.length() > 0) null else app.api.download(path, target)
        BookCache.trim(target.parentFile)
        mimeHint ?: served?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(target.extension.lowercase(Locale.ROOT))
            ?: if (file.format.equals("pdf", true)) "application/pdf" else "application/octet-stream"
    } catch (e: Exception) {
        Toast.makeText(context, R.string.ebooks_download_failed, Toast.LENGTH_LONG).show()
        return
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", target)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.ebooks_no_viewer, Toast.LENGTH_LONG).show()
    }
}
