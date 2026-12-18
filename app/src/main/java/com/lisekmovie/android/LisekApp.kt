package com.lisekmovie.android

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.lisekmovie.android.data.ApiClient
import com.lisekmovie.android.download.Offline
import com.lisekmovie.android.audio.AudioPlayer
import com.lisekmovie.android.audio.BookPlayer
import com.lisekmovie.android.data.AppSettings
import com.lisekmovie.android.update.Updater
import com.lisekmovie.android.tv.TvHome
import com.lisekmovie.android.data.Fingerprints
import com.lisekmovie.android.data.PinningTrust
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.ClientInfo
import com.lisekmovie.android.data.PlaybackStore
import com.lisekmovie.android.data.ServerEntry
import com.lisekmovie.android.data.ServerStore
import com.lisekmovie.android.data.Session
import com.lisekmovie.android.data.User
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** App-wide objects: saved servers, the current session and the HTTP clients. */
class LisekApp : Application(), SingletonImageLoader.Factory {
    lateinit var store: ServerStore
        private set
    lateinit var api: ApiClient
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var settings: AppSettings
        private set

    /** New versions from GitHub Releases: check, download, install. */
    lateinit var updater: Updater
        private set

    /** Client for images and music streams: adds the session header for the signed-in server only. */
    lateinit var mediaHttp: OkHttpClient
        private set

    /** Films and episodes saved on this phone for offline viewing. */
    val offline: Offline by lazy { Offline(this) }

    /** Video player choices: languages, subtitles, autoplay. */
    val playback: PlaybackStore by lazy { PlaybackStore(this) }

    /** The music player (background playback through AudioService). */
    private val audioLazy = lazy { AudioPlayer(this) }
    val audio: AudioPlayer by audioLazy

    /** The audiobook player, on the same ExoPlayer and media session as music. */
    private val bookLazy = lazy { BookPlayer(this) }
    val book: BookPlayer by bookLazy

    /** Ends the music of the old session (on the main thread, where the player lives). */
    private fun stopAudio() {
        Handler(Looper.getMainLooper()).post {
            if (bookLazy.isInitialized()) book.sessionChanged()
            if (audioLazy.isInitialized()) audio.sessionChanged()
        }
    }

    private val sessionState = MutableStateFlow<Session?>(null)
    private val accountState = MutableStateFlow<User?>(null)

    /** The signed-in account as the server has it (picture, administrator), once it is loaded. */
    val account: StateFlow<User?> get() = accountState
    private val serversState = MutableStateFlow<List<ServerEntry>>(emptyList())

    /** The signed-in session, or null: the UI shows the server list. */
    val session: StateFlow<Session?> get() = sessionState
    val servers: StateFlow<List<ServerEntry>> get() = serversState

    /** Work that must finish even after a screen closes (final playback report, logout). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Set when a session ended on its own (expired or revoked): the login form opens for it. */
    val expiredServerId = MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        store = ServerStore(this)
        com.lisekmovie.android.data.NetworkState.start(this)
        refreshPins()
        // Every client (API, images, streams, updates) checks certificates the same way (data/Tls.kt).
        http = PinningTrust(::pinFor).install(OkHttpClient.Builder())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val info = ClientInfo(
            client = "LisekMovie Android",
            device = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").trim(),
            deviceId = store.deviceId,
            version = BuildConfig.VERSION_NAME,
        )
        api = ApiClient(
            http = http,
            info = info,
            session = { sessionState.value },
            onUnauthorized = ::sessionExpired,
        )
        mediaHttp = http.newBuilder().addInterceptor(sessionHeader()).build()
        settings = AppSettings(this)
        updater = Updater(this, http, settings, appScope)
        updater.start()
        serversState.value = sortedServers()
        offline.start()
        // Connect to the last used server automatically when it still has a session.
        store.lastServerId?.let { id -> serversState.value.firstOrNull { it.id == id }?.let(::open) }
    }

    /** Opens [server] with its saved session. False when it has none: sign in first. */
    fun open(server: ServerEntry): Boolean {
        val base = server.baseUrl ?: return false
        val token = store.token(server.id) ?: return false
        accountState.value = null
        sessionState.value = Session(server, base, token, server.username.orEmpty())
        // Warm the address-specific capability cache in parallel with Home.
        appScope.launch { runCatching { api.features() } }
        touch(server)
        // Downloads of this server go on, and positions watched offline go back to it.
        offline.resumeWaiting()
        offline.syncSoon()
        // The account's language may have been changed in the web panel since the last visit.
        appScope.launch { runCatching { refreshAccount()?.let { applyLanguage(it.uiLanguage) } } }
        return true
    }

    /** Loads the account again; null when the session changed meanwhile. */
    suspend fun refreshAccount(): User? {
        val server = sessionState.value?.server?.id
        val me = api.me()
        if (sessionState.value?.server?.id != server) return null
        accountState.value = me
        return me
    }

    /** Sets the account's picture (a JPEG), or removes it (null). */
    suspend fun setAvatar(image: ByteArray?) {
        if (image == null) api.deleteAvatar() else api.uploadAvatar(image, "image/jpeg")
        refreshAccount()
    }

    fun signedIn(server: ServerEntry, token: String, username: String, language: String?) {
        applyLanguage(language)
        val updated = server.copy(username = username)
        store.saveToken(server.id, token)
        saveServer(updated)
        open(updated)
    }

    /** Sets the account's interface language on the server, then here. */
    suspend fun setLanguage(language: String) {
        applyLanguage(api.setLanguage(language).uiLanguage.ifEmpty { language })
    }

    /** The server replaced the session after a password change: keep the new token. */
    fun passwordChanged(token: String) {
        val current = sessionState.value ?: return
        store.saveToken(current.server.id, token)
        sessionState.value = current.copy(token = token)
    }

    /** Back to the server list; the session stays saved for a quick switch back. */
    fun switchServer() {
        stopAudio()
        store.lastServerId = null
        sessionState.value = null
    }

    /** Ends the session on the server and forgets the token on this device. */
    suspend fun logout() {
        val current = sessionState.value ?: return
        api.logout()
        store.clearToken(current.server.id)
        TvHome.clear(this)
        switchServer()
    }

    fun saveServer(entry: ServerEntry) {
        store.upsert(entry)
        refreshPins()
        serversState.value = sortedServers()
    }

    // ---- accepted certificates (data/Tls.kt) ----------------------------------------------

    /** Certificates accepted on the add-server page and not saved yet, by `host:port`. */
    private val acceptedPins = ConcurrentHashMap<String, String>()

    @Volatile
    private var savedPins: Map<String, String> = emptyMap()

    /** The fingerprint accepted for `host:port`, or null: the system decides. */
    fun pinFor(key: String): String? = acceptedPins[key] ?: savedPins[key]

    fun pinFor(url: HttpUrl): String? = pinFor(Fingerprints.key(url.host, url.port))

    /** The user accepted this certificate for [url] (after seeing its fingerprint). */
    fun acceptCertificate(url: HttpUrl, sha256: String) {
        acceptedPins[Fingerprints.key(url.host, url.port)] = sha256
        // Connections made with the old decision are not reused.
        http.connectionPool.evictAll()
    }

    private fun refreshPins() {
        savedPins = store.servers().mapNotNull { s ->
            val url = s.baseUrl ?: return@mapNotNull null
            val pin = s.certSha256 ?: return@mapNotNull null
            Fingerprints.key(url.host, url.port) to pin
        }.toMap()
    }

    fun removeServer(id: String) {
        if (sessionState.value?.server?.id == id) {
            stopAudio()
            sessionState.value = null
        }
        store.remove(id)
        offline.store.removeServer(id)
        refreshPins()
        serversState.value = sortedServers()
    }

    fun hasSession(serverId: String): Boolean = store.hasToken(serverId)

    /** Bumped when the interface language changes: open activities recreate themselves. */
    val languageChanges = MutableStateFlow(0)

    private fun applyLanguage(language: String?) {
        if (AppLanguage.setAccount(this, language)) languageChanges.value++
    }

    private fun sessionExpired() {
        val current = sessionState.value ?: return
        stopAudio()
        store.clearToken(current.server.id)
        appScope.launch { TvHome.clear(this@LisekApp) }
        expiredServerId.value = current.server.id
        sessionState.value = null
    }

    private fun touch(server: ServerEntry) {
        store.lastServerId = server.id
        store.upsert(server.copy(lastUsedAt = System.currentTimeMillis()))
        serversState.value = sortedServers()
    }

    private fun sortedServers() = store.servers().sortedByDescending { it.lastUsedAt }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(com.lisekmovie.android.data.ImageVariantInterceptor { api })
                add(OkHttpNetworkFetcherFactory(callFactory = { mediaHttp }))
            }
            .crossfade(true)
            .build()

    /**
     * Images (`/api/media/{id}/poster` and friends) need the session. It goes in
     * the header, never in the URL, and only to the server we are signed in to.
     */
    private fun sessionHeader() = Interceptor { chain ->
        val request = chain.request()
        val base = sessionState.value?.baseUrl
        val auth = api.authorization()
        if (base != null && auth != null && request.url.host == base.host && request.url.port == base.port) {
            chain.proceed(request.newBuilder().header("Authorization", auth).build())
        } else {
            chain.proceed(request)
        }
    }
}
