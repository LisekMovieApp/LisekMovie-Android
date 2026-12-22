package com.lisekmovie.android.player

import android.media.MediaCodecList
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lisekmovie.android.R
import com.lisekmovie.android.ui.theme.Tokens

/** How a value looks for playback: drawn as a coloured dot in front of it. */
enum class Rating { Good, Warn, Bad, Neutral }

data class StatsRow(val label: String, val value: String, val rating: Rating? = null)

data class StatsGroup(val title: String, val rows: List<StatsRow>)

/**
 * What the statistics show: the server's mode with its reasons, groups of rows, a
 * one-line summary for the bar, and the last minute of buffer and network.
 */
data class PlaybackStats(
    val mode: String,
    val modeRating: Rating,
    val reasons: String?,
    val groups: List<StatsGroup>,
    val summary: String,
    val history: StatsHistory.Snapshot,
)

/** Off, a one-line bar, or the full panel; the Info key goes through them in turn. */
enum class StatsLevel { Off, Bar, Full }

/** The last [SIZE] seconds of buffer and network estimate, and when stalls began. */
class StatsHistory {
    private val buffer = ArrayDeque<Float>()
    private val network = ArrayDeque<Float>()

    fun add(bufferSeconds: Float, networkBitsPerSecond: Float) {
        buffer.addLast(bufferSeconds)
        network.addLast(networkBitsPerSecond)
        while (buffer.size > SIZE) buffer.removeFirst()
        while (network.size > SIZE) network.removeFirst()
    }

    fun clear() {
        buffer.clear()
        network.clear()
    }

    /** [stalls] are the start times of stalls (ms); those within the last minute are marked. */
    fun snapshot(stalls: Collection<Long>, now: Long) = Snapshot(
        buffer.toList(),
        network.toList(),
        stalls.map { (now - it) / 1000f }.filter { it in 0f..SIZE.toFloat() },
    )

    /** [stallsAgo] in seconds before now. */
    data class Snapshot(val buffer: List<Float>, val network: List<Float>, val stallsAgo: List<Float>)

    companion object {
        const val SIZE = 60
    }
}

// ---- names -------------------------------------------------------------------------------

/** "H.264", "HEVC", "E-AC-3" for a MIME type, a codecs string or an ffmpeg codec name. */
internal fun codecName(raw: String?): String? {
    val c = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val name = c.substringAfter('/').substringBefore('.')
    return when (name) {
        "avc", "avc1", "avc3", "h264" -> "H.264"
        "hevc", "hev1", "hvc1", "h265" -> "HEVC"
        "av01", "av1" -> "AV1"
        "x-vnd.on2.vp9", "vp9", "vp09" -> "VP9"
        "x-vnd.on2.vp8", "vp8" -> "VP8"
        "mpeg2", "mpeg2video", "mpeg2-video" -> "MPEG-2"
        "mp4v-es", "mpeg4", "mp4v" -> "MPEG-4"
        "dolby-vision", "dvhe", "dvh1", "dvav", "dva1" -> "Dolby Vision"
        "mp4a-latm", "mp4a", "aac" -> "AAC"
        "ac3", "ac-3" -> "AC-3"
        "eac3", "e-ac-3", "ec-3" -> "E-AC-3"
        "eac3-joc" -> "E-AC-3 Atmos"
        "true-hd", "truehd" -> "TrueHD"
        "vnd.dts", "dts", "dca" -> "DTS"
        "vnd.dts.hd", "dts-hd" -> "DTS-HD"
        "opus" -> "Opus"
        "flac" -> "FLAC"
        "mpeg", "mp3" -> "MP3"
        "vorbis" -> "Vorbis"
        "raw", "pcm", "pcm_s16le", "pcm_s24le" -> "PCM"
        else -> name.uppercase()
    }
}

/** The server writes "H264" in a line such as "1080p · H264 · SDR"; the rest of the panel says "H.264". */
internal fun spelledCodecs(label: String): String =
    label.split(" · ").joinToString(" · ") { if (it.lowercase() in setOf("h264", "avc", "h265")) codecName(it).orEmpty() else it }

/** The whole size from a `Content-Range` header ("bytes 0-99/1234"). */
internal fun totalFromRange(header: String?): Long? = header?.substringAfterLast('/')?.trim()?.toLongOrNull()?.takeIf { it > 0 }

/** Bits per second of a file [bytes] long that lasts [seconds]. */
internal fun averageBitrate(bytes: Long, seconds: Double?): Long? =
    seconds?.takeIf { it > 1 }?.let { (bytes * 8 / it).toLong() }

/** "2.0", "5.1", "7.1" or "3 ch". */
internal fun channelsName(channels: Int?): String? = when (channels) {
    null, 0 -> null
    1 -> "1.0"
    2 -> "2.0"
    6 -> "5.1"
    8 -> "7.1"
    else -> "$channels ch"
}

/** "1080p" for a picture size (the larger side decides for wide films). */
internal fun resolutionName(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return null
    val h = maxOf(height, width * 9 / 16)
    return when {
        h >= 2000 -> "4K"
        h >= 1400 -> "1440p"
        h >= 1000 -> "1080p"
        h >= 700 -> "720p"
        else -> "${height}p"
    }
}

/** Whether a decoder is a hardware one, and whose chip: null maker for a software decoder. */
internal data class DecoderKind(val hardware: Boolean, val maker: String?)

internal fun decoderKind(name: String): DecoderKind {
    val n = name.lowercase()
    val software = n.startsWith("omx.google.") || n.startsWith("c2.android.") ||
        n.contains(".sw.") || n.endsWith(".sw") || n.startsWith("omx.ffmpeg") || n.contains("ffmpeg")
    val hardware = if (Build.VERSION.SDK_INT >= 29) {
        runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == name }?.isHardwareAccelerated
        }.getOrNull() ?: !software
    } else {
        !software
    }
    if (!hardware) return DecoderKind(false, null)
    val maker = when {
        "exynos" in n || n.startsWith("omx.sec.") -> "Exynos"
        "qti" in n || "qcom" in n -> "Qualcomm"
        "mtk" in n || "mediatek" in n -> "MediaTek"
        "amlogic" in n -> "Amlogic"
        "nvidia" in n -> "NVIDIA"
        "realtek" in n || n.startsWith("c2.rtk") -> "Realtek"
        "hisi" in n -> "HiSilicon"
        "brcm" in n || "broadcom" in n -> "Broadcom"
        "goldfish" in n -> "emulator"
        else -> name.split('.').getOrNull(1)?.takeIf { it.isNotBlank() }
    }
    return DecoderKind(true, maker)
}

// ---- drawing -------------------------------------------------------------------------------

private val Amber = Tokens.Warning
private val Network = Color(0xFF6AA9FF)

private fun Rating.color(): Color = when (this) {
    Rating.Good -> Tokens.Success
    Rating.Warn -> Amber
    Rating.Bad -> Tokens.Error
    Rating.Neutral -> Tokens.TextSubtle
}

@Composable
private fun Dot(rating: Rating, size: Int, modifier: Modifier = Modifier) {
    Box(modifier.padding(end = 7.dp).size(size.dp).background(rating.color(), CircleShape))
}

/** The one-line summary at the top of the picture. */
@Composable
internal fun StatsBar(stats: PlaybackStats, isTv: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(Color(0xCC0A0A0A), RoundedCornerShape(50))
            .border(1.dp, Tokens.White10, RoundedCornerShape(50))
            .padding(horizontal = if (isTv) 20.dp else 16.dp, vertical = if (isTv) 9.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(stats.modeRating, if (isTv) 10 else 9)
        Text(
            stats.summary,
            color = Color.White,
            fontSize = if (isTv) 17.sp else 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The full statistics on a phone: the mode with its reasons on top, then picture,
 * sound and network one under the other.
 */
@Composable
internal fun StatsPanel(stats: PlaybackStats, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .background(PanelColor, shape)
            .border(1.dp, Tokens.White10, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(stringResource(R.string.stats_title), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Mode(stats, isTv = false)
        stats.groups.forEach { Group(it, isTv = false) }
        Chart(stats.history, isTv = false)
    }
}

/**
 * The full statistics on a TV: wide and low, in three columns, so that it ends above
 * the subtitles and all of it is seen without scrolling, which a remote cannot do here.
 */
@Composable
internal fun TvStatsPanel(stats: PlaybackStats, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .background(PanelColor, shape)
            .border(1.dp, Tokens.White10, shape)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Mode(stats, isTv = true)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1.15f)) { stats.groups.firstOrNull()?.let { Group(it, isTv = true) } }
            Column(Modifier.weight(1f)) { stats.groups.drop(1).dropLast(1).forEach { Group(it, isTv = true) } }
            Column(Modifier.weight(1.15f)) {
                stats.groups.drop(1).lastOrNull()?.let { Group(it, isTv = true) }
                Chart(stats.history, isTv = true)
            }
        }
    }
}

private val PanelColor = Color(0xF00E0E0E)

/** How the server sends the film, with its reasons; on a TV also how to close the panel. */
@Composable
private fun Mode(stats: PlaybackStats, isTv: Boolean) {
    val body = if (isTv) 16.sp else 14.sp
    val small = if (isTv) 13.sp else 12.sp
    Column(
        Modifier
            .fillMaxWidth()
            .background(stats.modeRating.color().copy(alpha = 0.12f), Tokens.RadiusLg)
            .border(1.dp, stats.modeRating.color().copy(alpha = 0.35f), Tokens.RadiusLg)
            .padding(horizontal = 12.dp, vertical = if (isTv) 7.dp else 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(stats.modeRating, if (isTv) 10 else 9)
            Text(stats.mode, color = Color.White, fontSize = body, lineHeight = body * 1.25f, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (isTv) Text(stringResource(R.string.stats_close), color = Tokens.TextMuted, fontSize = small)
        }
        stats.reasons?.let {
            Text(
                it,
                color = Tokens.TextBody,
                fontSize = small,
                lineHeight = small * 1.25f,
                maxLines = if (isTv) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp),
            )
        }
    }
}

@Composable
private fun Group(group: StatsGroup, isTv: Boolean) {
    if (group.rows.isEmpty()) return
    val body = if (isTv) 15.sp else 14.sp
    val label = if (isTv) 14.sp else 13.sp
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(group.title, color = Tokens.Gold, fontSize = label, lineHeight = label * 1.25f, fontWeight = FontWeight.SemiBold)
        group.rows.forEach { row ->
            Row {
                Text(row.label, color = Tokens.TextMuted, fontSize = label, lineHeight = body * 1.25f, modifier = Modifier.width(if (isTv) 100.dp else 104.dp))
                Row(Modifier.weight(1f)) {
                    row.rating?.let { Dot(it, 8, Modifier.padding(top = 5.dp)) }
                    Text(row.value, color = Color.White, fontSize = body, lineHeight = body * 1.25f)
                }
            }
        }
    }
}

/** The last minute as lines, with what they mean under it. */
@Composable
private fun Chart(history: StatsHistory.Snapshot, isTv: Boolean) {
    if (history.buffer.size < 2) return
    val small = if (isTv) 13.sp else 12.sp
    Spacer(Modifier.height(10.dp))
    Sparkline(history, Modifier.fillMaxWidth().height(if (isTv) 44.dp else 36.dp))
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Legend(Tokens.Gold, stringResource(R.string.stats_legend_buffer), small)
        Legend(Network, stringResource(R.string.stats_legend_network), small)
        Legend(Tokens.Error, stringResource(R.string.stats_legend_stall), small)
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.stats_legend_span), color = Tokens.TextMuted, fontSize = small, maxLines = 1)
    }
}

@Composable
private fun Legend(color: Color, text: String, size: TextUnit) {
    Box(Modifier.padding(end = 5.dp).size(width = 10.dp, height = 3.dp).background(color, CircleShape))
    Text(text, color = Tokens.TextMuted, fontSize = size, maxLines = 1, modifier = Modifier.padding(end = 10.dp))
}

/** Top of the chart for the buffer: 30 s, or more when more is loaded, so the line never sticks to the edge. */
internal fun bufferTop(values: List<Float>): Float = maxOf(30f, (values.maxOrNull() ?: 0f) * 1.1f)

/** Buffer (gold, up to [bufferTop]) and network estimate (blue, scaled to its own peak); red lines at stalls. */
@Composable
private fun Sparkline(history: StatsHistory.Snapshot, modifier: Modifier) {
    Canvas(modifier) {
        val step = size.width / (StatsHistory.SIZE - 1)
        fun line(values: List<Float>, top: Float, color: Color, width: Float) {
            if (values.size < 2 || top <= 0f) return
            val start = StatsHistory.SIZE - values.size
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = (start + i) * step
                val y = size.height - (v.coerceIn(0f, top) / top) * size.height * 0.92f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width))
        }
        drawLine(Tokens.White10, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        line(history.network, (history.network.maxOrNull() ?: 0f) * 1.1f, Network.copy(alpha = 0.85f), 1.6.dp.toPx())
        line(history.buffer, bufferTop(history.buffer), Tokens.Gold, 2.2.dp.toPx())
        history.stallsAgo.forEach { ago ->
            val x = size.width - ago * step
            drawLine(Tokens.Error, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        }
    }
}
