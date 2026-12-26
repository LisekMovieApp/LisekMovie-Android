package com.lisekmovie.android.data

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Data types the server sends and receives (the subset this client uses).
// Field names follow the server's JSON. Every field that a server could leave
// out has a default, and unknown fields are ignored (see ApiClient.json), so an
// older or newer server does not break decoding. Image fields (`*_url`) are
// server-relative paths; ApiClient.absolute() turns them into URLs.

@Serializable
data class Health(
    val status: String = "",
    val service: String = "",
    val version: String = "",
)

@Serializable
data class Status(
    @SerialName("setup_required") val setupRequired: Boolean = false,
    @SerialName("database_connected") val databaseConnected: Boolean = true,
)

@Serializable
data class User(
    val id: String = "",
    val username: String = "",
    @SerialName("is_admin") val isAdmin: Boolean = false,
    @SerialName("must_change_password") val mustChangePassword: Boolean = false,
    @SerialName("ui_language") val uiLanguage: String = "",
    /** `/api/users/{id}/avatar?v=...`, or null without a picture (only `GET /api/auth/me` has it). */
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

/** Answer of `POST /api/users/me/avatar`. */
@Serializable
internal data class AvatarResponse(@SerialName("avatar_url") val avatarUrl: String? = null)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    val client: String,
    val device: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("client_version") val clientVersion: String,
    /** Asks for a refresh token. No default value: the JSON encoder would leave it out. */
    val refresh: Boolean,
)

/** `POST /api/auth/refresh`. */
@Serializable
internal data class RefreshRequest(@SerialName("refresh_token") val refreshToken: String)

/** `POST /api/auth/device/start`: who asks for a sign-in code. */
@Serializable
data class DeviceCodeStartRequest(
    val client: String,
    val device: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("client_version") val clientVersion: String,
    // No defaults here: the JSON encoder leaves default values out.
    val platform: String,
)

/** `POST /api/auth/device/start`: the code to approve on another device. */
@Serializable
data class DeviceCodeStart(
    /** Secret the app polls with; never shown. */
    @SerialName("device_code") val deviceCode: String,
    /** What the user types, e.g. `ACDE-FGHJ`. */
    @SerialName("user_code") val userCode: String,
    /** The approval page (`{server}/link`). */
    @SerialName("verification_uri") val verificationUri: String = "",
    @SerialName("verification_uri_complete") val verificationUriComplete: String = "",
    @SerialName("expires_in") val expiresIn: Long = 600,
    /** Seconds between polls. */
    val interval: Long = 5,
) {
    override fun toString() = "DeviceCodeStart(userCode=$userCode, expiresIn=$expiresIn)"
}

/**
 * `POST /api/auth/device/token`. `refresh = true` asks for a session that
 * the app renews by itself (see [SessionAuth]).
 * No default value: the JSON encoder would leave it out.
 */
@Serializable
data class DeviceCodeTokenRequest(
    @SerialName("device_code") val deviceCode: String,
    val refresh: Boolean,
)

/** One poll of a device code. */
sealed interface DevicePoll {
    /** Not decided yet: poll again after the interval. */
    data object Pending : DevicePoll

    /** Polled too fast: wait 5 s longer from now on. */
    data object SlowDown : DevicePoll

    /** The user refused. */
    data object Denied : DevicePoll

    /** The code expired or was used: start again. */
    data object Expired : DevicePoll

    /** Approved: signed in. */
    data class Approved(val login: LoginResponse) : DevicePoll
}

@Serializable
data class LanguageRequest(@SerialName("ui_language") val uiLanguage: String)

@Serializable
data class PasswordRequest(
    @SerialName("current_password") val currentPassword: String?,
    @SerialName("new_password") val newPassword: String,
)

@Serializable
data class LoginResponse(
    val token: String,
    /** For `POST /api/auth/refresh`; null on servers without refresh tokens. */
    @SerialName("refresh_token") val refreshToken: String? = null,
    /** Seconds [token] lives, when it can be renewed. */
    @SerialName("expires_in") val expiresIn: Long? = null,
    val user: User = User(),
)

@Serializable
data class MediaItem(
    val id: String = "",
    val title: String = "",
    @SerialName("item_type") val itemType: String = "",
    val year: Int? = null,
    val overview: String? = null,
    @SerialName("poster_url") val posterUrl: String = "",
    @SerialName("backdrop_url") val backdropUrl: String = "",
    @SerialName("logo_url") val logoUrl: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("item_count") val itemCount: Long? = null,
    val badge: String? = null,
    val certification: String? = null,
) {
    val isSeries: Boolean get() = itemType == "series" || itemType == "tv_show" || itemType == "show"
    val isCollection: Boolean get() = itemType == "collection"
}

@Serializable
data class HomeFeed(
    val hero: MediaItem? = null,
    val top10: List<MediaItem> = emptyList(),
    @SerialName("recently_added") val recentlyAdded: List<MediaItem> = emptyList(),
    val recommended: List<MediaItem> = emptyList(),
    val popular: List<MediaItem> = emptyList(),
)

/** One entry of `GET /api/me/list`: the viewer's state of one item. */
@Serializable
data class WatchState(
    val id: String = "",
    val title: String = "",
    @SerialName("item_type") val itemType: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("position_seconds") val positionSeconds: Double = 0.0,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val watched: Boolean = false,
    val favorite: Boolean = false,
) {
    /** Started and not finished: what "continue watching" lists (same rule as the web panel). */
    val inProgress: Boolean
        get() = !watched && positionSeconds > 0 && (durationSeconds ?: 0.0) > 0

    val progress: Float
        get() {
            val d = durationSeconds ?: return 0f
            return if (d > 0) (positionSeconds / d).toFloat().coerceIn(0f, 1f) else 0f
        }

    val minutesLeft: Int
        get() = (((durationSeconds ?: 0.0) - positionSeconds) / 60.0).roundToInt().coerceAtLeast(1)
}

@Serializable
data class Library(
    val id: String = "",
    val name: String = "",
    @SerialName("library_type") val libraryType: String = "",
    val subtitle: String? = null,
    @SerialName("subtitle_in_nav") val subtitleInNav: Boolean = true,
) {
    /** The administrator's subtitle ("Anime" of "Series"), null when there is none. */
    val subtitleText: String? get() = subtitle?.trim()?.takeIf { it.isNotEmpty() }

    /** The subtitle for the top bar, where the administrator can turn it off. */
    val navSubtitle: String? get() = subtitleText.takeIf { subtitleInNav }

    /** Films and series: a poster grid with details pages. */
    val isVideo: Boolean get() = libraryType == "movies" || libraryType == "tv_shows"

    val isMusic: Boolean get() = libraryType == "music"

    val isAudiobooks: Boolean get() = libraryType == "audiobooks"

    val isEbooks: Boolean get() = libraryType == "ebooks"

    /** Libraries this version shows in the top bar. */
    val isShown: Boolean get() = isVideo || isMusic || isAudiobooks || isEbooks
}

@Serializable
data class LibraryPage(
    val library: Library = Library(),
    val items: List<MediaItem> = emptyList(),
    val page: Int = 1,
    @SerialName("page_size") val pageSize: Int = 0,
    val total: Long = 0,
) {
    val hasMore: Boolean get() = page.coerceAtLeast(1).toLong() * pageSize.coerceAtLeast(1) < total
}

enum class LibrarySort(val wire: String) { TitleAsc("title_asc"), TitleDesc("title_desc"), Recent("recent") }

@Serializable
data class CrewMember(
    val name: String = "",
    @SerialName("person_id") val personId: String? = null,
)

@Serializable
data class ItemDetails(
    @SerialName("original_title") val originalTitle: String? = null,
    val tagline: String? = null,
    val genres: List<String> = emptyList(),
    @SerialName("runtime_minutes") val runtimeMinutes: Long? = null,
    val rating: Double? = null,
    val directors: List<CrewMember> = emptyList(),
    val writers: List<CrewMember> = emptyList(),
    val studios: List<String> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    @SerialName("chapters_generated") val chaptersGenerated: Boolean = false,
    /** The file's picture, audio and subtitles (films); null until the file was probed. */
    val video: VideoSummary? = null,
    @SerialName("audio_tracks") val audioTracks: List<AudioTrack> = emptyList(),
    @SerialName("subtitle_tracks") val subtitleTracks: List<SubtitleTrack> = emptyList(),
    @SerialName("default_audio_index") val defaultAudioIndex: Int? = null,
)

/** "1080p · H.264 · HDR" line of the details page. */
@Serializable
data class VideoSummary(
    val label: String = "",
    val resolution: String? = null,
    val codec: String? = null,
    val hdr: String? = null,
)

/** Library page rows (`/api/libraries/{id}/recent|collections|recommended|popular`). */
enum class LibraryRow(val path: String) { Recent("recent"), Collections("collections"), Recommended("recommended"), Popular("popular") }

@Serializable
data class LibraryRowResponse(val items: List<MediaItem> = emptyList())

/** What the library's "Shuffle" plays: a film, or an episode of a random series. */
@Serializable
data class RandomPick(
    @SerialName("item_id") val itemId: String,
    @SerialName("item_type") val itemType: String = "",
    val title: String = "",
)

/**
 * Seek-bar previews (`GET /api/media/{id}/trickplay`): thumbnail n shows the moment
 * n × [intervalSeconds]; it is on sheet n / (columns × rows), in reading order.
 */
@Serializable
data class TrickplayManifest(
    @SerialName("interval_seconds") val intervalSeconds: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val columns: Int = 0,
    val rows: Int = 0,
    val count: Int = 0,
    val sheets: List<String> = emptyList(),
) {
    /** Where the thumbnail for [seconds] is: sheet index and its tile rectangle (left, top). */
    fun tileAt(seconds: Double): Tile? {
        if (seconds.isNaN() || seconds < 0 || count <= 0 || intervalSeconds <= 0 || columns <= 0 || rows <= 0) return null
        val index = minOf(count - 1, (seconds / intervalSeconds).toInt())
        val perSheet = columns * rows
        val sheet = index / perSheet
        if (sheet >= sheets.size) return null
        val cell = index % perSheet
        return Tile(sheet, (cell % columns) * width, (cell / columns) * height, width, height)
    }

    data class Tile(val sheet: Int, val x: Int, val y: Int, val width: Int, val height: Int)
}

/** A chapter, or an evenly spaced scene when the file has none (web "Sceny"). */
@Serializable
data class Chapter(
    val index: Int = 0,
    val title: String? = null,
    @SerialName("start_seconds") val startSeconds: Double = 0.0,
    @SerialName("image_url") val imageUrl: String = "",
)

@Serializable
data class ItemFlags(
    val watched: Boolean = false,
    val favorite: Boolean = false,
)

@Serializable
data class SeasonCard(
    val season: Int = 0,
    val name: String? = null,
    @SerialName("air_year") val airYear: Int? = null,
    @SerialName("episode_count") val episodeCount: Int = 0,
    @SerialName("unwatched_count") val unwatchedCount: Int = 0,
    @SerialName("poster_url") val posterUrl: String = "",
    @SerialName("play_id") val playId: String = "",
)

@Serializable
data class SeasonCardsResponse(val items: List<SeasonCard> = emptyList())

@Serializable
data class Episode(
    val id: String = "",
    val episode: Int = 0,
    @SerialName("end_episode") val endEpisode: Int? = null,
    val title: String? = null,
    val overview: String? = null,
    @SerialName("runtime_minutes") val runtimeMinutes: Long? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("position_seconds") val positionSeconds: Double = 0.0,
    val watched: Boolean = false,
    @SerialName("thumb_url") val thumbUrl: String = "",
) {
    val number: String
        get() = if (endEpisode != null && endEpisode > episode) "E$episode-E$endEpisode" else "E$episode"

    /** Watched share, or null when not started or already watched. */
    val progress: Float?
        get() {
            if (watched || positionSeconds <= 0) return null
            val d = durationSeconds ?: runtimeMinutes?.let { it * 60.0 } ?: return null
            return if (d > 0) (positionSeconds / d).toFloat().coerceIn(0f, 1f) else null
        }
}

@Serializable
data class SeasonPage(
    val season: Int = 0,
    val name: String? = null,
    val episodes: List<Episode> = emptyList(),
)

// ---- playback (`POST /api/media/{id}/playback`) ------------------------------

/**
 * What this device can decode. The server's `ClientCapabilities` uses
 * `deny_unknown_fields`, so only the fields below may be sent.
 */
@Serializable
data class ClientCapabilities(
    val family: String,
    val containers: List<String>,
    @SerialName("video_codecs") val videoCodecs: List<String>,
    @SerialName("audio_codecs") val audioCodecs: List<String>,
    @SerialName("max_audio_channels") val maxAudioChannels: Int,
    @SerialName("hdr_formats") val hdrFormats: List<String>,
    val hls: String,
    val interlaced: Boolean,
    @SerialName("max_width") val maxWidth: Int,
    @SerialName("max_height") val maxHeight: Int,
)

/** Body of a playback start. `deny_unknown_fields` on the server: nulls are left out. */
@Serializable
data class StartRequest(
    val client: ClientCapabilities? = null,
    @SerialName("start_position_seconds") val startPositionSeconds: Double? = null,
    @SerialName("audio_stream_index") val audioStreamIndex: Int? = null,
    @SerialName("max_height") val maxHeight: Int? = null,
    @SerialName("max_bitrate_kbps") val maxBitrateKbps: Int? = null,
    /** Subtitle track id picked before play (`s<index>` or `x<n>`). */
    val subtitle: String? = null,
)

/** One audio stream of the file; [index] goes back as udio_stream_index. */
@Serializable
data class AudioTrack(
    val index: Int = 0,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
    val channels: Int? = null,
    @SerialName("channel_layout") val channelLayout: String? = null,
    @SerialName("is_default") val isDefault: Boolean = false,
)

@Serializable
data class SubtitleTrack(
    val id: String = "",
    val kind: String = "",
    val forced: Boolean = false,
    @SerialName("is_default") val isDefault: Boolean = false,
    val external: Boolean = false,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
    val url: String? = null,
)

@Serializable
data class StartResponse(
    @SerialName("session_id") val sessionId: String = "",
    @SerialName("item_id") val itemId: String = "",
    val title: String = "",
    @SerialName("stream_url") val streamUrl: String = "",
    @SerialName("position_seconds") val positionSeconds: Double = 0.0,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val mode: String = "",
    val hls: Boolean = false,
    @SerialName("subtitle_tracks") val subtitleTracks: List<SubtitleTrack> = emptyList(),
    @SerialName("selected_subtitle") val selectedSubtitle: String? = null,
    @SerialName("audio_tracks") val audioTracks: List<AudioTrack> = emptyList(),
    @SerialName("selected_audio_stream_index") val selectedAudioStreamIndex: Int? = null,
    /** Picture height of the file: only lower qualities are offered. */
    @SerialName("source_height") val sourceHeight: Int? = null,
    /** Why the server does not play the file as it is (statistics). */
    val reasons: List<String> = emptyList(),
    val delivered: DeliveredStreams? = null,
)

/** What the server actually sends (`StartResponse.delivered`). */
@Serializable
data class DeliveredStreams(
    @SerialName("video_codec") val videoCodec: String = "",
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("tone_mapped") val toneMapped: Boolean = false,
    @SerialName("audio_codec") val audioCodec: String? = null,
    @SerialName("audio_channels") val audioChannels: Int? = null,
)

@Serializable
data class PlaybackProgress(
    @SerialName("session_id") val sessionId: String,
    @SerialName("position_seconds") val positionSeconds: Double,
    @SerialName("duration_seconds") val durationSeconds: Double,
    val paused: Boolean,
    /** heartbeat, play, pause, seek, ended or stop. */
    val event: String,
)

@Serializable
data class ProgressAck(
    @SerialName("resume_position_seconds") val resumePositionSeconds: Double = 0.0,
    val watched: Boolean = false,
    @SerialName("next_report_seconds") val nextReportSeconds: Int = 0,
)

@Serializable
data class NextEpisode(
    val id: String = "",
    val title: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("backdrop_url") val backdropUrl: String = "",
)

// ---- search, people, collections, my list (/api/search, /api/people, ...) -----

@Serializable
data class EpisodeHit(
    val id: String = "",
    @SerialName("series_title") val seriesTitle: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val title: String = "",
    @SerialName("thumb_url") val thumbUrl: String = "",
)

@Serializable
data class PersonHit(
    @SerialName("person_id") val personId: String = "",
    val name: String = "",
    /** "Actor", "Director" or "Writer". */
    val role: String = "",
    val character: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
)

/** GET /api/search; the music and book groups are not shown by this version. */
@Serializable
data class SearchResults(
    val query: String = "",
    val movies: List<MediaItem> = emptyList(),
    val series: List<MediaItem> = emptyList(),
    val episodes: List<EpisodeHit> = emptyList(),
    val collections: List<MediaItem> = emptyList(),
    val people: List<PersonHit> = emptyList(),
) {
    val isEmpty: Boolean
        get() = movies.isEmpty() && series.isEmpty() && episodes.isEmpty() && collections.isEmpty() && people.isEmpty()
}

/** One credit of a film or series (GET /api/media/{id}/people). */
@Serializable
data class Credit(
    @SerialName("person_id") val personId: String = "",
    val name: String = "",
    val role: String = "",
    val character: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
)

@Serializable
data class CreditsResponse(val items: List<Credit> = emptyList())

@Serializable
data class FilmographyItem(
    val item: MediaItem = MediaItem(),
    val roles: List<String> = emptyList(),
    val character: String? = null,
)

@Serializable
data class Person(
    val id: String = "",
    val name: String = "",
    val biography: String? = null,
    @SerialName("birth_date") val birthDate: String? = null,
    @SerialName("death_date") val deathDate: String? = null,
    @SerialName("birth_place") val birthPlace: String? = null,
    val age: Int? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    val filmography: List<FilmographyItem> = emptyList(),
)

@Serializable
data class Collection(
    val id: String = "",
    val name: String = "",
    @SerialName("item_count") val itemCount: Long = 0,
    @SerialName("first_year") val firstYear: Int? = null,
    @SerialName("last_year") val lastYear: Int? = null,
    @SerialName("poster_url") val posterUrl: String = "",
    @SerialName("backdrop_url") val backdropUrl: String = "",
    val items: List<MediaItem> = emptyList(),
)

@Serializable
data class LibraryLetter(val letter: String = "", val index: Long = 0)

@Serializable
data class LibraryLetters(val letters: List<LibraryLetter> = emptyList())

/** PUT /api/media/{id}/state and .../seasons/{n}/state: only the fields sent change. */
@Serializable
data class FlagsRequest(
    val watched: Boolean? = null,
    val favorite: Boolean? = null,
)

// ---- live TV: IPTV channels (/api/livetv) and the server's own channels (/api/tv) -----

/** A programme in the guide (both sources). Times are ISO-8601 UTC. */
@Serializable
data class LiveProgram(
    val title: String = "",
    val subtitle: String? = null,
    @SerialName("starts_at") val startsAt: String = "",
    @SerialName("ends_at") val endsAt: String = "",
)

/** GET /api/livetv/channels (IPTV) or GET /api/tv/channels (own); [own] tells them apart. */
@Serializable
data class LiveChannel(
    val id: String = "",
    val name: String = "",
    val number: String? = null,
    @SerialName("group_title") val groupTitle: String? = null,
    @SerialName("has_logo") val hasLogo: Boolean = false,
    @SerialName("logo_url") val logoUrl: String? = null,
    val now: LiveProgram? = null,
    val next: LiveProgram? = null,
    val own: Boolean = false,
)

@Serializable
data class LiveTvStatus(
    val available: Boolean = false,
    @SerialName("channel_count") val channelCount: Int = 0,
)

@Serializable
data class LivePlayRequest(val transcode: Boolean = false)

/** A started channel: [streamUrl] is an HLS playlist with a viewer ticket in its path. */
@Serializable
data class LiveSession(
    @SerialName("session_id") val sessionId: String = "",
    @SerialName("stream_url") val streamUrl: String = "",
    @SerialName("channel_id") val channelId: String = "",
    val name: String = "",
)

@Serializable
data class ErrorBody(
    @SerialName("error_code") val errorCode: String? = null,
    val message: String? = null,
    /** Seconds to wait before the next try (with 429). */
    @SerialName("retry_after") val retryAfter: Double? = null,
)

// ---- downloads (/api/me/access, /api/media/{id}/download-ticket) -------------

@Serializable
data class MyAccess(
    @SerialName("can_download") val canDownload: Boolean = false,
    val restricted: Boolean = false,
)

@Serializable
data class DownloadTicket(
    /** Server-relative URL with `?ticket=`; no header needed. */
    val url: String = "",
    @SerialName("file_name") val fileName: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    @SerialName("expires_in") val expiresIn: Long = 0,
)
