package com.lisekmovie.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Error of one API call. [status] is the HTTP status, or 0 when the server
 * could not be reached. [code] is the server's `error_code` when it sent one.
 */
class ApiException(
    val status: Int,
    val code: String?,
    message: String? = null,
    /** Set when the connection failed on the server's certificate (data/Tls.kt). */
    val certificate: CertificateIssue? = null,
    /** Why the server could not be reached (status 0, code `connect`). */
    val problem: ConnectionProblem? = null,
    /** Seconds to wait before the next try, when the server said so (429). */
    val retryAfter: Long? = null,
) : IOException(message ?: "HTTP $status ${code.orEmpty()}") {
    val isUnauthorized: Boolean get() = status == 401

    companion object {
        /** The server could not be reached: [error] from the connection. */
        fun unreachable(error: IOException): ApiException {
            // The server's answer to a session renewal (SessionAuth), passed on as it is.
            if (error is ApiException) return error
            val issue = Fingerprints.issueIn(error)
            if (issue != null) return ApiException(0, "certificate", error.message, issue)
            return ApiException(0, "connect", error.message, problem = ConnectionProblem.of(error, NetworkState.online.value))
        }
    }
}

/** Why the server could not be reached, told apart so the user knows where to look. */
enum class ConnectionProblem {
    /** This device has no network. */
    NoNetwork,

    /** The server's name cannot be found (DNS). */
    NameNotFound,

    /** The computer answers but LisekMovie does not listen: stopped or starting. */
    Refused,

    /** Nothing answers: the server is off, or WireGuard is not connected. */
    NoAnswer,
    ;

    companion object {
        fun of(error: Throwable, online: Boolean): ConnectionProblem {
            if (!online) return NoNetwork
            val chain = generateSequence(error) { it.cause }.take(8).toList()
            val text = chain.joinToString(" ") { it.message.orEmpty() }.lowercase()
            return when {
                "enetunreach" in text || "network is unreachable" in text -> NoNetwork
                chain.any { it is java.net.UnknownHostException } -> NameNotFound
                "econnrefused" in text || "connection refused" in text -> Refused
                else -> NoAnswer
            }
        }
    }
}

/**
 * Whether the same call may work later: no connection, a restarting or busy server.
 * Not for answers that will not change (wrong password, not found).
 */
fun Throwable.isTemporary(): Boolean {
    val e = this as? ApiException ?: return this is IOException
    if (e.certificate != null) return false
    return (e.status == 0 && e.code == "connect") || e.status == 429 || e.status in 500..599
}

/** Who this client is, sent at login and in every Authorization header. */
data class ClientInfo(
    val client: String,
    val device: String,
    val deviceId: String,
    val version: String,
)

/**
 * Minimal LisekMovie API client (see LisekMovie-Desktop docs/SERVER_API.md).
 *
 * [signedHttp] adds the session header and renews the session ([SessionAuth]).
 * The session token goes only in the `Authorization` header, never in a URL.
 * Media streams use the item-scoped `?ticket=` the server puts in `stream_url`.
 */
class ApiClient(
    val http: OkHttpClient,
    private val signedHttp: OkHttpClient,
    private val info: ClientInfo,
    private val session: () -> Session?,
    private val onUnauthorized: () -> Unit,
) {
    // ---- public endpoints --------------------------------------------------

    /** `GET /api/health` on [baseUrl]: is this a LisekMovie server? */
    suspend fun health(baseUrl: HttpUrl): Health =
        call(Request.Builder().url(join(baseUrl, "api/health")).build(), serializer(), authed = false)

    /** `GET /api/client/hello` on [baseUrl]: which server is this? Older servers answer 404. */
    suspend fun hello(baseUrl: HttpUrl): ClientHello =
        call(Request.Builder().url(join(baseUrl, "api/client/hello")).build(), serializer(), authed = false)

    /** `GET /api/status` on [baseUrl]: setup done and database up? */
    suspend fun status(baseUrl: HttpUrl): Status =
        call(Request.Builder().url(join(baseUrl, "api/status")).build(), serializer(), authed = false)

    /** `POST /api/auth/login`. The password is sent once and never stored. */
    suspend fun login(baseUrl: HttpUrl, username: String, password: String): LoginResponse {
        val body = LoginRequest(
            username = username.trim(),
            password = password,
            client = info.client,
            device = info.device,
            deviceId = info.deviceId,
            clientVersion = info.version,
            refresh = true,
        )
        val request = Request.Builder()
            .url(join(baseUrl, "api/auth/login"))
            .post(encode(body))
            .build()
        return call(request, serializer(), authed = false)
    }

    /**
     * `POST /api/auth/device/start` (server API 1): a short code the user
     * approves on another device (`/link` in the web panel). An older server
     * answers 404.
     */
    suspend fun startDeviceCode(baseUrl: HttpUrl): DeviceCodeStart {
        val body = DeviceCodeStartRequest(
            client = info.client,
            device = info.device,
            deviceId = info.deviceId,
            clientVersion = info.version,
            platform = "android",
        )
        val request = Request.Builder()
            .url(join(baseUrl, "api/auth/device/start"))
            .post(encode(body))
            .build()
        return call(request, serializer(), authed = false)
    }

    /**
     * `POST /api/auth/device/token`: one poll. Call it every `interval`
     * seconds (plus 5 after [DevicePoll.SlowDown]).
     */
    suspend fun pollDeviceCode(baseUrl: HttpUrl, deviceCode: String): DevicePoll {
        val request = Request.Builder()
            .url(join(baseUrl, "api/auth/device/token"))
            .post(encode(DeviceCodeTokenRequest(deviceCode, refresh = true)))
            .build()
        return try {
            DevicePoll.Approved(call(request, serializer<LoginResponse>(), authed = false))
        } catch (e: ApiException) {
            if (e.status != 400) throw e
            when (e.code) {
                "authorization_pending" -> DevicePoll.Pending
                "slow_down" -> DevicePoll.SlowDown
                "access_denied" -> DevicePoll.Denied
                else -> DevicePoll.Expired
            }
        }
    }

    // ---- signed-in endpoints ----------------------------------------------

    suspend fun logout() {
        runCatching { send("POST", "api/auth/logout", JsonElement.serializer().nullable, emptyBody()) }
    }

    /** `POST /api/admin/panel-ticket`: the panel's page, signed in once. An older server answers 404. */
    suspend fun panelTicket(inApp: Boolean): PanelTicket =
        send("POST", "api/admin/panel-ticket", PanelTicket.serializer(), encode(PanelTicketRequest(inApp)))

    /** Ends the session [token] of a closed panel; the app's own session goes on. */
    suspend fun endPanelSession(baseUrl: HttpUrl, token: String) {
        val request = Request.Builder()
            .url(join(baseUrl, "api/auth/logout"))
            .header("Authorization", authorization(token))
            .post(emptyBody())
            .build()
        call(request, JsonElement.serializer().nullable, authed = false)
    }

    /** `GET /api/auth/me`: the signed-in account, for its interface language. */
    suspend fun me(): User = get("api/auth/me")

    // ---- e-books -----------------------------------------------------------------

    /** `GET /api/ebooks/{library}/books?q=&filter=&sort=`. */
    suspend fun ebooks(libraryId: String, query: String?, filter: String?, sort: String): List<Ebook> {
        val params = listOfNotNull(
            "sort=" + param(sort),
            filter?.let { "filter=" + param(it) },
            query?.let { "q=" + param(it) },
        ).joinToString("&")
        return get("api/ebooks/${seg(libraryId)}/books?$params")
    }

    suspend fun ebook(id: String): EbookDetail = get("api/ebooks/books/${seg(id)}")

    suspend fun ebooksContinue(): List<Ebook> = get("api/ebooks/continue")

    suspend fun comic(fileId: String): ComicInfo = get("api/ebooks/files/${seg(fileId)}/pages")

    suspend fun ebookProgress(bookId: String, progress: EbookProgressRequest) {
        send("PUT", "api/ebooks/books/${seg(bookId)}/progress", JsonElement.serializer().nullable, encode(progress))
    }

    /** Adds a bookmark, highlight or note to a book; returns it with its id. */
    suspend fun addAnnotation(bookId: String, annotation: AnnotationRequest): EbookAnnotation =
        send("POST", "api/ebooks/books/${seg(bookId)}/annotations", EbookAnnotation.serializer(), encode(annotation))

    suspend fun deleteAnnotation(id: String) {
        send("DELETE", "api/ebooks/annotations/${seg(id)}", JsonElement.serializer().nullable, null)
    }

    /** A server file as text (a book's cleaned HTML or its text). */
    suspend fun text(path: String): String = raw(path) { it.body?.string().orEmpty() }

    /**
     * Saves a server file to [target] (through a temporary file, so a broken download
     * never looks complete); returns its Content-Type.
     */
    suspend fun download(path: String, target: java.io.File): String? = raw(path) { r ->
        target.parentFile?.mkdirs()
        val part = java.io.File(target.path + ".part")
        r.body?.byteStream()?.use { input -> part.outputStream().use { input.copyTo(it) } }
        if (!part.renameTo(target)) {
            target.delete()
            if (!part.renameTo(target)) throw ApiException(0, "save")
        }
        r.header("Content-Type")
    }

    private suspend fun <T> raw(path: String, read: (okhttp3.Response) -> T): T = withContext(Dispatchers.IO) {
        val base = session()?.baseUrl ?: throw ApiException(401, "missing_token")
        val request = Request.Builder().url(join(base, path)).build()
        signedHttp.newCall(request).readApi { r ->
            if (!r.isSuccessful) {
                if (r.code == 401) onUnauthorized()
                throw refusal(r, r.body?.string().orEmpty())
            }
            read(r)
        }
    }

    /** One row of a library page. */
    suspend fun libraryRow(libraryId: String, row: LibraryRow): List<MediaItem> =
        get<LibraryRowResponse>("api/libraries/${seg(libraryId)}/${row.path}").items

    /** The library's "Shuffle"; null when it has nothing to play. */
    suspend fun randomPick(libraryId: String, preferUnwatched: Boolean): RandomPick? = try {
        get("api/libraries/${seg(libraryId)}/random?prefer_unwatched=$preferUnwatched")
    } catch (e: ApiException) {
        if (e.status == 404 && e.code != "library_not_found") null else throw e
    }

    /** Seek-bar previews; null until the server has made them. */
    suspend fun trickplay(itemId: String): TrickplayManifest? = try {
        get("api/media/${seg(itemId)}/trickplay")
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    /** `PUT /api/users/me/language`: the account's interface language (`pl` or `en`). */
    suspend fun setLanguage(language: String): User =
        send("PUT", "api/users/me/language", serializer(), encode(LanguageRequest(language)))

    /** Uploads the account's picture (JPEG, PNG, WebP or GIF, up to 10 MB); returns its new path. */
    suspend fun uploadAvatar(image: ByteArray, mime: String): String? =
        send("POST", "api/users/me/avatar", AvatarResponse.serializer(), image.toRequestBody(mime.toMediaType())).avatarUrl

    /**
     * The server's feature flags from `/api/client/hello` (empty for servers without it).
     * Asked once per server address.
     */
    suspend fun features(): List<String> {
        val base = session()?.baseUrl ?: return emptyList()
        featureCache[base]?.let { return it.features }
        val capabilities = try {
            val hello = call(Request.Builder().url(join(base, "api/client/hello")).build(), ClientHello.serializer(), authed = false)
            if (hello.product == "lisek-server") hello else ClientHello()
        } catch (e: ApiException) {
            // Older servers: 404, or the web panel's page instead of JSON. Others: ask again later.
            if (e.status == 0 || e.status >= 500) return emptyList()
            ClientHello()
        }
        featureCache[base] = capabilities
        return capabilities.features
    }

    private val featureCache = java.util.concurrent.ConcurrentHashMap<HttpUrl, ClientHello>()

    /** Never block an image request on server discovery. */
    internal fun imageVariant(url: String, width: Int, height: Int): String? {
        val base = session()?.baseUrl ?: return null
        return featureCache[base]?.variantFor(base, url, width, height)
    }

    /** `POST /api/reports`: a bug report with an optional picture (feature `bug_reports`). */
    suspend fun sendBugReport(report: BugReportRequest, screenshot: ByteArray?, screenshotType: String?): BugReportCreated {
        val body = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addPart(
                okhttp3.Headers.headersOf("Content-Disposition", "form-data; name=\"report\""),
                json.encodeToString(BugReportRequest.serializer(), report).toRequestBody(JSON),
            )
        if (screenshot != null && screenshotType != null) {
            val extension = when (screenshotType) {
                "image/jpeg" -> "jpg"
                "image/webp" -> "webp"
                else -> "png"
            }
            body.addFormDataPart("screenshot", "screenshot.$extension", screenshot.toRequestBody(screenshotType.toMediaType()))
        }
        return send("POST", "api/reports", BugReportCreated.serializer(), body.build())
    }

    /** `POST /api/syncplay/rooms`: opens a room to watch an item together (feature `syncplay`); gives its code. */
    suspend fun openRoom(itemId: String, position: Double): String =
        send("POST", "api/syncplay/rooms", RoomCreated.serializer(), encode(RoomRequest(itemId, position))).code

    /** What a room plays; 404 when it is gone. */
    suspend fun room(code: String): Room = get("api/syncplay/rooms/${seg(code)}")

    suspend fun deleteAvatar() {
        send("DELETE", "api/users/me/avatar", JsonElement.serializer().nullable, null)
    }

    /**
     * `POST /api/auth/password`. The server ends the old session and answers with a new one.
     * [baseUrl] and [token] name a session that is not the current one: the restricted
     * session of a login that must change its temporary password first.
     */
    suspend fun changePassword(current: String?, new: String, baseUrl: HttpUrl? = null, token: String? = null): LoginResponse {
        val body = encode(PasswordRequest(current, new))
        if (baseUrl == null || token == null) return send("POST", "api/auth/password", serializer(), body)
        val request = Request.Builder()
            .url(join(baseUrl, "api/auth/password"))
            .post(body)
            .header("Authorization", authorization(token))
            .build()
        return call(request, serializer(), authed = false)
    }

    suspend fun home(): HomeFeed = get("api/home")
    suspend fun watchList(): List<WatchState> = get("api/me/list")
    suspend fun libraries(): List<Library> = get("api/libraries")

    suspend fun libraryItems(
        libraryId: String,
        page: Int,
        pageSize: Int,
        sort: LibrarySort,
        letter: String? = null,
        query: String? = null,
    ): LibraryPage {
        val filters = buildString {
            if (!letter.isNullOrEmpty()) append("&letter=").append(param(letter))
            if (!query.isNullOrBlank()) append("&q=").append(param(query.trim()))
        }
        return get("api/libraries/${seg(libraryId)}/items?page=$page&page_size=$pageSize&sort=${sort.wire}$filters")
    }

    suspend fun letters(libraryId: String, sort: LibrarySort): LibraryLetters =
        get("api/libraries/${seg(libraryId)}/letters?sort=${sort.wire}")

    // ---- live TV (web lib/livetv/api.ts): own channels first, then IPTV; one failing source does not hide the other.

    /** Whether the server has any channel for this account. */
    suspend fun liveTvAvailable(): Boolean = coroutineScope {
        val own = async { runCatching { get<List<LiveChannel>>("api/tv/channels").size } }
        val iptv = async { runCatching { get<LiveTvStatus>("api/livetv/status") } }
        val ownCount = own.await().getOrDefault(0)
        val status = iptv.await().getOrNull()
        ownCount > 0 || (status?.available == true && status.channelCount > 0)
    }

    suspend fun liveChannels(): List<LiveChannel> = coroutineScope {
        val own = async { runCatching { get<List<LiveChannel>>("api/tv/channels").map { it.copy(own = true, logoUrl = if (it.hasLogo) "/api/tv/channels/${seg(it.id)}/logo" else null) } } }
        val iptv = async { runCatching { get<List<LiveChannel>>("api/livetv/channels") } }
        val a = own.await()
        val b = iptv.await()
        if (a.isFailure && b.isFailure) throw b.exceptionOrNull()!!
        a.getOrDefault(emptyList()) + b.getOrDefault(emptyList())
    }

    suspend fun playLive(channel: LiveChannel, transcode: Boolean = false): LiveSession =
        if (channel.own) {
            send("POST", "api/tv/channels/${seg(channel.id)}/play", LiveSession.serializer(), encode(JsonObject(emptyMap())))
        } else {
            send("POST", "api/livetv/channels/${seg(channel.id)}/play", LiveSession.serializer(), encode(LivePlayRequest(transcode)))
        }

    /** Ends a channel session (the stream stops when nobody else watches). */
    suspend fun stopLive(sessionId: String, own: Boolean) {
        val path = if (own) "api/tv/sessions/${seg(sessionId)}" else "api/livetv/sessions/${seg(sessionId)}"
        runCatching { send("DELETE", path, JsonElement.serializer().nullable, null) }
    }

    /** `GET /api/search`: [query] is 2 to 100 characters. */
    suspend fun search(query: String, limit: Int = 20): SearchResults =
        get("api/search?q=${param(query.trim())}&limit=$limit")

    suspend fun people(itemId: String): List<Credit> = get<CreditsResponse>("api/media/${seg(itemId)}/people").items
    suspend fun person(id: String): Person = get("api/people/${seg(id)}")
    suspend fun collection(id: String): Collection = get("api/collections/${seg(id)}")

    /** The collection a film belongs to, or null when it is in none. */
    suspend fun collectionOf(itemId: String): Collection? = try {
        get<Collection?>("api/media/${seg(itemId)}/collection")?.takeIf { it.id.isNotEmpty() }
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    /** Watched / favourite of one item for this account (the server answers 204). */
    suspend fun setState(itemId: String, flags: FlagsRequest) {
        send("PUT", "api/media/${seg(itemId)}/state", JsonElement.serializer().nullable, encode(flags))
    }

    /** Watched / favourite of every episode of one season. */
    suspend fun setSeasonState(seriesId: String, season: Int, flags: FlagsRequest) {
        send("PUT", "api/media/${seg(seriesId)}/seasons/$season/state", JsonElement.serializer().nullable, encode(flags))
    }

    suspend fun mediaItem(id: String): MediaItem = get("api/media/${seg(id)}")
    suspend fun itemDetails(id: String): ItemDetails = get("api/media/${seg(id)}/details")

    /** Whether the file is missing or was replaced; null on servers without the feature. */
    suspend fun fileStatus(id: String): FileStatus? =
        if (FileStatus.FEATURE in features()) get<FileStatus>("api/media/${seg(id)}/file-status") else null

    /** The file marks of every card. Ask at most every five minutes. */
    suspend fun fileFlags(): FileFlags =
        if (FileStatus.FEATURE in features()) get("api/media/file-flags") else FileFlags()

    suspend fun itemState(id: String): ItemFlags = get("api/media/${seg(id)}/state")
    suspend fun seasonCards(seriesId: String): List<SeasonCard> =
        gone(SeasonCardsResponse()) { get("api/media/${seg(seriesId)}/season-cards") }.items

    suspend fun season(seriesId: String, season: Int): SeasonPage =
        gone(SeasonPage()) { get("api/media/${seg(seriesId)}/seasons/$season/episodes") }

    /**
     * Servers differ in how they answer for a series or season with nothing to show:
     * an empty list, or 404. Both are an empty answer.
     */
    private inline fun <T> gone(empty: T, call: () -> T): T = try {
        call()
    } catch (e: ApiException) {
        if (e.status == 404) empty else throw e
    }

    suspend fun watchStateOf(id: String): WatchState? = watchList().firstOrNull { it.id == id }

    suspend fun startPlayback(itemId: String, request: StartRequest): StartResponse =
        send("POST", "api/media/${seg(itemId)}/playback", serializer(), encode(request))

    suspend fun reportProgress(progress: PlaybackProgress): ProgressAck =
        send("POST", "api/telemetry/playback-progress", serializer(), encode(progress))

    // ---- downloads (offline viewing) ------------------------------------------

    /** `GET /api/me/access`: may this account download? */
    suspend fun myAccess(): MyAccess = get("api/me/access")

    /**
     * `POST /api/media/{id}/download-ticket`: a URL for the original file that works
     * without the session header for some hours, with HTTP Range for resuming.
     */
    suspend fun downloadTicket(itemId: String): DownloadTicket =
        send("POST", "api/media/${seg(itemId)}/download-ticket", serializer(), encode(JsonObject(emptyMap())))

    suspend fun nextEpisode(itemId: String): NextEpisode? = try {
        get<NextEpisode?>("api/media/${seg(itemId)}/next")?.takeIf { it.id.isNotEmpty() }
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    // ---- music (desktop lisek-core client.rs) ------------------------------------

    /** Albums of a library. The server has no paging here: one list, up to its limit of 2000. */
    suspend fun musicAlbums(libraryId: String, query: String?, genre: String?): List<Album> =
        get(musicList(libraryId, "albums", query, genre, "limit=2000"))

    /** Every artist of a library (the server ignores limit and offset). */
    suspend fun musicArtists(libraryId: String, query: String?): List<Artist> =
        get(musicList(libraryId, "artists", query, null, null))

    /** One page of tracks. */
    suspend fun musicTracks(libraryId: String, query: String?, genre: String?, limit: Int, offset: Int): List<Track> =
        get(musicList(libraryId, "tracks", query, genre, "limit=$limit&offset=$offset"))

    suspend fun musicGenres(libraryId: String): List<Genre> = get("api/music/${seg(libraryId)}/genres")

    private fun musicList(libraryId: String, kind: String, query: String?, genre: String?, paging: String?): String {
        val params = listOfNotNull(
            paging,
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { "q=${param(it)}" },
            genre?.let { "genre=${param(it)}" },
        ).joinToString("&")
        return "api/music/${seg(libraryId)}/$kind" + if (params.isEmpty()) "" else "?$params"
    }

    suspend fun album(id: String): AlbumDetail = get("api/music/albums/${seg(id)}")
    suspend fun artist(id: String): ArtistDetail = get("api/music/artists/${seg(id)}")

    /** The account's liked tracks. */
    suspend fun likedTracks(): List<Track> = get("api/music/liked")

    suspend fun likeTrack(id: String, liked: Boolean) {
        send("PUT", "api/music/tracks/${seg(id)}/like", JsonElement.serializer().nullable, encode(LikeRequest(liked)))
    }

    /** Lyrics of a track, or null when it has none. */
    suspend fun lyrics(id: String): Lyrics? = try {
        get<Lyrics>("api/music/tracks/${seg(id)}/lyrics").takeIf { it.text.isNotBlank() }
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    suspend fun playlists(): List<Playlist> = get("api/music/playlists")
    suspend fun playlist(id: String): PlaylistDetail = get("api/music/playlists/${seg(id)}")

    /** A new playlist with [trackIds]; returns its id. */
    suspend fun createPlaylist(name: String, trackIds: List<String>): String =
        send("POST", "api/music/playlists", CreatedPlaylist.serializer(), encode(PlaylistRequest(name.trim(), trackIds))).id

    suspend fun addToPlaylist(id: String, trackIds: List<String>) {
        send("POST", "api/music/playlists/${seg(id)}/tracks", JsonElement.serializer().nullable, encode(TrackIdsRequest(trackIds)))
    }

    suspend fun deletePlaylist(id: String) {
        send("DELETE", "api/music/playlists/${seg(id)}", JsonElement.serializer().nullable, null)
    }

    /** `POST /api/activity/heartbeat`: what the audio player plays. */
    // ---- audiobooks ------------------------------------------------------------

    /** `GET /api/audiobooks/{library}/books?q=&filter=&sort=`. */
    suspend fun audiobooks(libraryId: String, query: String?, filter: String?, sort: String?): List<Audiobook> {
        val params = listOfNotNull(
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { "q=${param(it)}" },
            filter?.let { "filter=${param(it)}" },
            sort?.let { "sort=${param(it)}" },
        ).joinToString("&")
        return get("api/audiobooks/${seg(libraryId)}/books" + if (params.isEmpty()) "" else "?$params")
    }

    suspend fun audiobook(id: String): AudiobookDetail = get("api/audiobooks/books/${seg(id)}")

    /** Books the viewer is listening to. */
    suspend fun audiobooksContinue(): List<Audiobook> = get("api/audiobooks/continue")

    suspend fun audiobookProgress(id: String, progress: AudiobookProgress) {
        send("PUT", "api/audiobooks/books/${seg(id)}/progress", JsonElement.serializer().nullable, encode(progress))
    }

    suspend fun addBookmark(bookId: String, position: Double, note: String? = null): Bookmark =
        send("POST", "api/audiobooks/books/${seg(bookId)}/bookmarks", Bookmark.serializer(), encode(BookmarkRequest(position.coerceAtLeast(0.0), note)))

    suspend fun deleteBookmark(id: String) {
        send("DELETE", "api/audiobooks/bookmarks/${seg(id)}", JsonElement.serializer().nullable, null)
    }

    suspend fun heartbeat(beat: Heartbeat) {
        send("POST", "api/activity/heartbeat", JsonElement.serializer().nullable, encode(beat))
    }

    // ---- URLs ------------------------------------------------------------------

    /** Absolute URL of a server-relative path (`poster_url`, `stream_url`, ...). */
    fun absolute(path: String): String? {
        if (path.isBlank()) return null
        val base = session()?.baseUrl ?: return null
        return join(base, path).toString()
    }

    private fun authorization(token: String): String = authorization(info, token)

    // ---- plumbing ----------------------------------------------------------------

    private suspend inline fun <reified T> get(path: String): T = send("GET", path, serializer<T>(), null)

    private suspend fun <T> send(method: String, path: String, de: KSerializer<T>, body: RequestBody?): T {
        val base = session()?.baseUrl ?: throw ApiException(401, "missing_token")
        val request = Request.Builder().url(join(base, path)).method(method, body).build()
        return call(request, de, authed = true)
    }

    private suspend fun <T> call(request: Request, de: KSerializer<T>, authed: Boolean): T =
        withContext(Dispatchers.IO) {
            if (authed && session() == null) throw ApiException(401, "missing_token")
            (if (authed) signedHttp else http).newCall(request).readApi { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    if (authed && r.code == 401) onUnauthorized()
                    throw refusal(r, text)
                }
                try {
                    json.decodeFromString(de, text.ifBlank { "null" })
                } catch (e: Exception) {
                    // HTML instead of JSON: usually not a LisekMovie server or a wrong path.
                    throw ApiException(r.code, "decode", e.message)
                }
            }
        }

    /** Status first, error_code second; the body may be empty or not JSON. */
    private fun refusal(response: okhttp3.Response, text: String): ApiException {
        val body = runCatching { json.decodeFromString<ErrorBody>(text) }.getOrNull()
        return ApiException(
            response.code,
            body?.errorCode,
            retryAfter = retryAfter(response) ?: body?.retryAfter?.let { kotlin.math.ceil(it).toLong() }?.takeIf { it > 0 },
        )
    }

    private inline fun <reified T> encode(value: T): RequestBody =
        json.encodeToString(serializer<T>(), value).toRequestBody(JSON)

    private fun emptyBody(): RequestBody = "{}".toRequestBody(JSON)

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
            isLenient = true
        }
        private val JSON = "application/json".toMediaType()

        /** `{base}/{path}`, where [path] may carry a query and may start with `/`. */
        fun join(base: HttpUrl, path: String): HttpUrl {
            val root = base.toString().trimEnd('/')
            val rel = path.trimStart('/')
            return "$root/$rel".toHttpUrlOrNull() ?: throw ApiException(0, "bad_url")
        }

        /** The `Authorization` header value for a session token. */
        fun authorization(info: ClientInfo, token: String): String =
            "LisekMovie Client=\"${safe(info.client)}\", Device=\"${safe(info.device)}\", " +
                "DeviceId=\"${safe(info.deviceId)}\", Version=\"${safe(info.version)}\", Token=\"$token\""

        private fun seg(value: String): String =
            java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        /** A query parameter value. */
        private fun param(value: String): String = seg(value)

        private fun safe(value: String): String =
            value.filter { (it.code in 0x21..0x7e || it == ' ') && it != '"' && it != '\\' && it != ',' }
    }
}

/** Called on Dispatchers.IO. Keep cancellation attached through body reads.
 * A write already in flight must retain its original completion semantics. */
internal suspend fun <T> okhttp3.Call.readApi(read: (okhttp3.Response) -> T): T {
    fun executeAndRead(): T {
        val response = try {
            execute()
        } catch (e: IOException) {
            throw ApiException.unreachable(e)
        }
        return response.use(read)
    }
    if (request().method != "GET") return executeAndRead()
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        if (continuation.isActive) continuation.resumeWith(runCatching { executeAndRead() })
    }
}
