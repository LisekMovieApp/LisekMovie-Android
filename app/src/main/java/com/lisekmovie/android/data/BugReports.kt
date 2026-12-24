package com.lisekmovie.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Bug reports sent to the server (`POST /api/reports`, feature `bug_reports` in
// `/api/client/hello`). The API is proposed in LisekMovie-Desktop
// proposals/BUG_REPORTS.md; the desktop and iOS clients send the same report.

object BugReports {
    /** Feature flag in `/api/client/hello`. */
    const val FEATURE = "bug_reports"
    const val MAX_DESCRIPTION = 5000
    const val MAX_LOG_BYTES = 256 * 1024
    const val MAX_SCREENSHOT_BYTES = 5 * 1024 * 1024

    /** Values of `category`, in the order the form shows them. */
    val CATEGORIES = listOf("playback", "ui", "account", "downloads", "other")

    private val SCHEME = Regex("""(?i)\b(bearer|basic)\s+[^\s"',;&)}\]]+""")
    private val KEY_VALUE = Regex(
        """(?i)((?<![A-Za-z0-9])(?:access_token|refresh_token|token|password|passwd|secret|api_key|ticket|authorization|cookie)"?\s*[:=]\s*"?)([^"\s&,;)}\]]+)""",
    )

    /**
     * Removes secrets from a log: `Bearer …` values and the values after `token`, `password`,
     * `secret`, `api_key`, `ticket`, `authorization` and `cookie`. Keeps the last
     * [MAX_LOG_BYTES] bytes, starting at a whole line.
     */
    fun redact(log: String): String {
        var text = log
        if (text.length > MAX_LOG_BYTES) {
            text = text.substring(text.length - MAX_LOG_BYTES)
            val newline = text.indexOf('\n')
            if (newline >= 0) text = text.substring(newline + 1)
        }
        text = SCHEME.replace(text) { "${it.groupValues[1]} [redacted]" }
        return KEY_VALUE.replace(text) { "${it.groupValues[1]}[redacted]" }
    }

    /** The image type of [bytes] from its signature (the types the server takes). */
    fun imageType(bytes: ByteArray): String? = when {
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size > 8 && bytes[0] == 0x89.toByte() && String(bytes, 1, 3, Charsets.US_ASCII) == "PNG" -> "image/png"
        bytes.size > 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
        else -> null
    }

    /**
     * This app's own log (logcat of this process: the app may read only its own lines),
     * the last few hundred lines, or an empty string when it cannot be read.
     */
    suspend fun appLog(): String = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder(
                "logcat", "-d", "-v", "threadtime", "-t", "800", "--pid=${android.os.Process.myPid()}",
            ).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            text
        }.getOrDefault("")
    }
}

/** The JSON part `report` of `POST /api/reports`. */
@Serializable
data class BugReportRequest(
    val description: String,
    val category: String = "other",
    @SerialName("app_version") val appVersion: String? = null,
    val platform: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    val device: String? = null,
    val language: String? = null,
    val screen: String? = null,
    @SerialName("media_id") val mediaId: String? = null,
    val log: String? = null,
)

/** Answer of `POST /api/reports`. */
@Serializable
data class BugReportCreated(
    val id: String = "",
    @SerialName("created_at") val createdAt: String? = null,
)

/** The part of `/api/client/hello` this client reads. */
@Serializable
data class ClientHello(
    val product: String? = null,
    @SerialName("server_id") val serverId: String? = null,
    @SerialName("server_name") val serverName: String? = null,
    val features: List<String> = emptyList(),
    @SerialName("image_variants") val imageVariants: List<Int> = emptyList(),
)
