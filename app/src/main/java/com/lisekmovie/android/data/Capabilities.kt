package com.lisekmovie.android.data

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * Builds the `ClientCapabilities` sent at playback start from the decoders
 * this device really has, so the server direct-plays what it can and
 * transcodes the rest. ExoPlayer plays mp4, mkv, webm and ts, plus HLS.
 */
object Capabilities {
    fun detect(context: Context): ClientCapabilities {
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
        fun has(mime: String) = decoders.any { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
        fun has10bit(mime: String, profile: Int) = decoders.any { info ->
            info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                runCatching { info.getCapabilitiesForType(mime).profileLevels.any { it.profile == profile } }
                    .getOrDefault(false)
        }

        val video = buildList {
            if (has(MediaFormat.MIMETYPE_VIDEO_AVC)) add("h264")
            if (has(MediaFormat.MIMETYPE_VIDEO_HEVC)) add("hevc")
            if (has10bit(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)) add("hevc_10bit")
            if (has(MediaFormat.MIMETYPE_VIDEO_VP9)) add("vp9")
            if (has10bit(MediaFormat.MIMETYPE_VIDEO_VP9, MediaCodecInfo.CodecProfileLevel.VP9Profile2)) add("vp9_10bit")
            if (Build.VERSION.SDK_INT >= 29 && has(MediaFormat.MIMETYPE_VIDEO_AV1)) {
                add("av1")
                if (has10bit(MediaFormat.MIMETYPE_VIDEO_AV1, MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10)) add("av1_10bit")
            }
            if (has(MediaFormat.MIMETYPE_VIDEO_MPEG2)) add("mpeg2video")
            if (has(MediaFormat.MIMETYPE_VIDEO_MPEG4)) add("mpeg4")
        }

        val audio = buildList {
            add("aac"); add("mp3"); add("flac"); add("opus"); add("vorbis")
            if (has(MediaFormat.MIMETYPE_AUDIO_AC3)) add("ac3")
            if (has(MediaFormat.MIMETYPE_AUDIO_EAC3)) add("eac3")
        }

        val tv = isTv(context)
        val metrics = context.resources.displayMetrics
        val width = maxOf(metrics.widthPixels, metrics.heightPixels)
        val height = minOf(metrics.widthPixels, metrics.heightPixels)
        // TVs feed a receiver or a soundbar; phones play stereo.
        val channels = if (tv && "ac3" in audio) 6 else 2

        return ClientCapabilities(
            family = if (tv) "tv" else "unknown",
            containers = listOf("mp4", "mkv", "webm", "ts", "mov"),
            videoCodecs = video,
            audioCodecs = audio,
            maxAudioChannels = channels,
            hdrFormats = emptyList(),
            hls = "native",
            interlaced = false,
            // A TV UI is often rendered at 1080p on a 4K panel: let TVs take 4K.
            maxWidth = if (tv) maxOf(width, 3840) else maxOf(width, 1920),
            maxHeight = if (tv) maxOf(height, 2160) else maxOf(height, 1080),
        )
    }

    fun isTv(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}
