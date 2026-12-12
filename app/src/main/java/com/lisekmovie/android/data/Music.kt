package com.lisekmovie.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

// Music models (LisekMovie-Desktop crates/lisek-core/src/music.rs). Every field has a
// default, so an older or newer server does not break decoding. Streams and covers need
// the session header: they are loaded through the app's authenticated HTTP client.

/** An album card (`AlbumRow`). */
@Serializable
data class Album(
    val id: String = "",
    @SerialName("library_id") val libraryId: String = "",
    val title: String = "",
    val artist: String = "",
    @SerialName("artist_id") val artistId: String = "",
    val year: Int? = null,
    val genre: String? = null,
    @SerialName("track_count") val trackCount: Int = 0,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("has_cover") val hasCover: Boolean = false,
    val compilation: Boolean = false,
) {
    /** Server-relative cover path, when the album has one. */
    val coverPath: String? get() = if (hasCover && id.isNotEmpty()) "/api/music/albums/$id/cover" else null
}

/** An artist card (`ArtistRow`). */
@Serializable
data class Artist(
    val id: String = "",
    val name: String = "",
    @SerialName("album_count") val albumCount: Int = 0,
    @SerialName("track_count") val trackCount: Int = 0,
    /** An album of the artist that has a cover. */
    @SerialName("cover_album_id") val coverAlbumId: String? = null,
) {
    val coverPath: String? get() = coverAlbumId?.takeIf { it.isNotEmpty() }?.let { "/api/music/albums/$it/cover" }
}

/** A track. */
@Serializable
data class Track(
    val id: String = "",
    @SerialName("library_id") val libraryId: String = "",
    val title: String = "",
    val artist: String = "",
    @SerialName("artist_id") val artistId: String = "",
    val album: String = "",
    @SerialName("album_id") val albumId: String = "",
    @SerialName("album_artist") val albumArtist: String = "",
    @SerialName("track_number") val trackNumber: Int? = null,
    @SerialName("disc_number") val discNumber: Int = 0,
    val year: Int? = null,
    val genre: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val codec: String? = null,
    @SerialName("has_cover") val hasCover: Boolean = false,
    @SerialName("has_lyrics") val hasLyrics: Boolean = false,
    val liked: Boolean = false,
    /** False: the server converts the stream, and seeking asks again with `?start=`. */
    val native: Boolean = true,
) {
    /**
     * Server-relative stream path, starting at [start] seconds. The start is only sent
     * for converted (not native) streams; native ones seek with HTTP ranges.
     */
    fun streamPath(start: Double = 0.0): String {
        val base = "/api/music/tracks/$id/stream"
        return if (!native && start > 0.5) "$base?start=${String.format(Locale.ROOT, "%.1f", start)}" else base
    }

    val coverPath: String? get() = if (hasCover && albumId.isNotEmpty()) "/api/music/albums/$albumId/cover" else null
}

/** `GET /api/music/albums/{id}`. */
@Serializable
data class AlbumDetail(val album: Album = Album(), val tracks: List<Track> = emptyList())

/** `GET /api/music/artists/{id}`. */
@Serializable
data class ArtistDetail(
    val id: String = "",
    @SerialName("library_id") val libraryId: String = "",
    val name: String = "",
    val albums: List<Album> = emptyList(),
    /** Albums of other artists (compilations) with tracks by this one. */
    @SerialName("appears_on") val appearsOn: List<Album> = emptyList(),
    @SerialName("top_tracks") val topTracks: List<Track> = emptyList(),
)

/** A genre from the tracks' tags (`GenreRow`). */
@Serializable
data class Genre(
    val name: String = "",
    @SerialName("album_count") val albumCount: Int = 0,
    @SerialName("track_count") val trackCount: Int = 0,
)

/** `GET /api/music/playlists` entry. */
@Serializable
data class Playlist(
    val id: String = "",
    val name: String = "",
    @SerialName("track_count") val trackCount: Int = 0,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** `GET /api/music/playlists/{id}`. */
@Serializable
data class PlaylistDetail(val id: String = "", val name: String = "", val tracks: List<Track> = emptyList())

@Serializable
internal data class CreatedPlaylist(val id: String = "")

@Serializable
internal data class PlaylistRequest(val name: String, @SerialName("track_ids") val trackIds: List<String>)

@Serializable
internal data class TrackIdsRequest(@SerialName("track_ids") val trackIds: List<String>)

@Serializable
internal data class LikeRequest(val liked: Boolean)

/** `GET /api/music/tracks/{id}/lyrics`. */
@Serializable
data class Lyrics(
    /** `lrc` (timed lines) or `plain`. */
    val kind: String = "",
    val text: String = "",
) {
    val timed: Boolean get() = kind == "lrc"

    /**
     * Timed lines of `lrc` lyrics, sorted by time; plain lyrics give one line per
     * text line at time 0.
     */
    fun lines(): List<Pair<Double, String>> {
        if (!timed) return text.lines().map { 0.0 to it }
        val out = mutableListOf<Pair<Double, String>>()
        for (raw in text.lines()) {
            var rest = raw.trim()
            val stamps = mutableListOf<Double>()
            while (rest.startsWith("[")) {
                val end = rest.indexOf(']')
                if (end < 0) break
                parseLrcTime(rest.substring(1, end))?.let(stamps::add)
                rest = rest.substring(end + 1)
            }
            stamps.forEach { out += it to rest.trim() }
        }
        return out.sortedBy { it.first }
    }

    // Not private: the generated serializer lives on this companion, and a
    // private one fails at run time (IllegalAccessError) in ApiClient.
    companion object {
        /** `mm:ss.xx` to seconds; tags like `ar:Name` give null. */
        private fun parseLrcTime(stamp: String): Double? {
            val colon = stamp.indexOf(':')
            if (colon < 0) return null
            val m = stamp.substring(0, colon).trim().toDoubleOrNull() ?: return null
            val s = stamp.substring(colon + 1).trim().toDoubleOrNull() ?: return null
            return m * 60 + s
        }
    }
}

/** `POST /api/activity/heartbeat` body: what the audio player plays. */
@Serializable
data class Heartbeat(
    val kind: String,
    @SerialName("subject_id") val subjectId: String,
    @SerialName("position_seconds") val positionSeconds: Double,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val playing: Boolean,
    /** Always sent (the desktop client sends it too). */
    val ended: Boolean,
)

/** Lists of a music library. */
enum class MusicTab { Albums, Artists, Tracks, Genres, Playlists, Liked }

/** `3:25` or `1:02:03`. */
fun formatDuration(seconds: Double?): String {
    val total = (seconds ?: 0.0).coerceAtLeast(0.0).toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}
