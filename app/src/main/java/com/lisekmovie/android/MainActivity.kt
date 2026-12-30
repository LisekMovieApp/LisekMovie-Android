package com.lisekmovie.android

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lisekmovie.android.data.AppLanguage
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.panel.PanelActivity
import com.lisekmovie.android.player.PlayerActivity
import com.lisekmovie.android.ui.books.AudiobookLibraryScreen
import com.lisekmovie.android.ui.books.AudiobookScreen
import com.lisekmovie.android.ui.books.BookMiniPlayer
import com.lisekmovie.android.ui.books.BookPlayerScreen
import com.lisekmovie.android.ui.books.EbookLibraryScreen
import com.lisekmovie.android.ui.books.EbookScreen
import com.lisekmovie.android.ui.browse.CollectionScreen
import com.lisekmovie.android.ui.browse.LiveTvScreen
import com.lisekmovie.android.ui.browse.MyListScreen
import com.lisekmovie.android.ui.browse.PersonScreen
import com.lisekmovie.android.ui.browse.SearchScreen
import com.lisekmovie.android.ui.components.LocalFileMarks
import com.lisekmovie.android.ui.components.RememberFocus
import com.lisekmovie.android.ui.details.DetailsScreen
import com.lisekmovie.android.ui.downloads.DownloadsScreen
import com.lisekmovie.android.ui.home.HomeScreen
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.library.LibraryScreen
import com.lisekmovie.android.ui.music.AlbumScreen
import com.lisekmovie.android.ui.music.ArtistScreen
import com.lisekmovie.android.ui.music.MiniPlayer
import com.lisekmovie.android.ui.music.MusicLibraryScreen
import com.lisekmovie.android.ui.music.NowPlayingScreen
import com.lisekmovie.android.ui.music.PlaylistScreen
import com.lisekmovie.android.ui.reader.ReaderScreen
import com.lisekmovie.android.ui.servers.EditServerScreen
import com.lisekmovie.android.ui.servers.LoginScreen
import com.lisekmovie.android.ui.servers.ServersScreen
import com.lisekmovie.android.ui.settings.DevNoticeBar
import com.lisekmovie.android.ui.settings.SettingsScreen
import com.lisekmovie.android.ui.settings.UpdateBar
import com.lisekmovie.android.ui.theme.LisekTheme
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    /** Language the screen was built in; another one (changed account) rebuilds it. */
    private var builtLanguage = ""

    private fun followLanguage() {
        builtLanguage = AppLanguage.current(this)
        lifecycleScope.launch {
            (application as LisekApp).languageChanges.collect {
                if (AppLanguage.current(this@MainActivity) != builtLanguage) recreate()
            }
        }
        // "Reload" from the administrator's panel: the pages load their data again.
        val reloads = (application as LisekApp).remote.reloadRequests
        val builtAt = reloads.value
        lifecycleScope.launch { reloads.collect { if (it != builtAt) recreate() } }
    }
    private val app get() = application as LisekApp

    /** Bumped when coming back from the player, so screens refresh progress. */
    private var resumeTick by mutableIntStateOf(0)

    /** The settings page is open: the update bar stays hidden there. */
    private var settingsOpen by mutableStateOf(false)

    /** The full music player is open: the mini player stays hidden there. */
    private var nowPlayingOpen by mutableStateOf(false)

    /** Set by the music notification: the main graph opens the full player. */
    private var openNowPlaying by mutableIntStateOf(0)

    /** Set by the download notification: the graph opens the downloads page. */
    private var openDownloads by mutableIntStateOf(0)

    /** A search sent by the system (the TV's voice search), opened by the main graph. */
    private var pendingSearch by mutableStateOf<String?>(null)

    /** A link from the TV's home screen (Watch Next, the app's channel): lisekmovie://play/{id}. */
    private var pendingLink by mutableStateOf<android.net.Uri?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_NOW_PLAYING -> openNowPlaying++
            ACTION_DOWNLOADS -> openDownloads++
            Intent.ACTION_SEARCH -> pendingSearch = intent.getStringExtra(SearchManager.QUERY)?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
            Intent.ACTION_VIEW -> pendingLink = intent.data?.takeIf { it.scheme == LINK_SCHEME }
        }
    }

    @Composable
    private fun NowPlayingRoute(nav: Nav, onBack: () -> Unit) {
        DisposableEffect(Unit) {
            nowPlayingOpen = true
            onDispose { nowPlayingOpen = false }
        }
        val book by app.book.state.collectAsState()
        if (book.active) BookPlayerScreen(app, nav, onBack) else NowPlayingScreen(app, nav, onBack)
    }

    @Composable
    private fun SettingsRoute(onBack: () -> Unit) {
        DisposableEffect(Unit) {
            settingsOpen = true
            onDispose { settingsOpen = false }
        }
        SettingsScreen(app, onBack)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        followLanguage()
        enableEdgeToEdge()
        handle(intent)
        val isTv = Capabilities.isTv(this)
        setContent {
            LisekTheme(isTv = isTv) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Tokens.Base)
                        .safeDrawingPadding(),
                ) {
                    val session by app.session.collectAsState()
                    // A new session (or none) starts a fresh navigation graph.
                    key(session?.server?.id, session != null) {
                        if (session == null) AuthGraph() else MainGraph()
                    }
                    Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (session != null && !nowPlayingOpen) {
                            MiniPlayer(app, onOpen = { openNowPlaying++ })
                            BookMiniPlayer(app, onOpen = { openNowPlaying++ })
                        }
                        // The settings page shows the update state itself, as "about" does on desktop.
                        if (!settingsOpen) UpdateBar(app.updater)
                        if (session != null && !settingsOpen) DevNoticeBar(app)
                    }
                }
            }
        }
    }

    override fun onRestart() {
        super.onRestart()
        resumeTick++
    }

    /** Server list, add/edit server, login. */
    @Composable
    private fun AuthGraph() {
        val nav = rememberNavController()
        val expired by app.expiredServerId.collectAsState()
        val start = expired?.let { "login/$it?expired=true" } ?: "servers"
        LaunchedEffect(openDownloads) {
            if (openDownloads > 0) {
                openDownloads = 0
                nav.navigate("downloads") { launchSingleTop = true }
            }
        }
        NavHost(nav, startDestination = start) {
            composable("servers") {
                ServersScreen(
                    app = app,
                    onAdd = { nav.navigate("edit") },
                    onEdit = { id -> nav.navigate("edit?id=$id") },
                    onLogin = { id -> nav.navigate("login/$id") },
                    onSettings = { nav.navigate("settings") { launchSingleTop = true } },
                    onDownloads = { nav.navigate("downloads") { launchSingleTop = true } },
                )
            }
            composable("settings") { SettingsRoute(onBack = { nav.popBackStack() }) }
            composable("downloads") { DownloadsScreen(app, onBack = { if (!nav.popBackStack()) nav.navigate("servers") }) }
            composable("edit?id={id}", listOf(navArgument("id") { type = NavType.StringType; nullable = true })) { entry ->
                EditServerScreen(
                    app = app,
                    serverId = entry.arguments?.getString("id"),
                    onSaved = { server ->
                        nav.popBackStack()
                        if (!app.open(server)) nav.navigate("login/${server.id}")
                    },
                    onBack = { nav.popBackStack() },
                )
            }
            composable(
                "login/{id}?expired={expired}",
                listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("expired") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                LoginScreen(
                    app = app,
                    serverId = entry.arguments?.getString("id").orEmpty(),
                    expired = entry.arguments?.getBoolean("expired") == true,
                    onBack = {
                        app.expiredServerId.value = null
                        if (!nav.popBackStack()) nav.navigate("servers")
                    },
                )
            }
        }
    }

    /** Home, libraries, details; the player is its own activity. */
    @Composable
    private fun MainGraph() {
        val nav = rememberNavController()
        val actions = remember {
            Nav(
                home = { nav.popBackStack("home", inclusive = false) },
                library = { library ->
                    val route = when {
                        library.isMusic -> "music/${library.id}"
                        library.isAudiobooks -> "audiobooks/${library.id}"
                        library.isEbooks -> "ebooks/${library.id}"
                        else -> "library/${library.id}"
                    }
                    nav.navigate(route) {
                        popUpTo("home")
                        launchSingleTop = true
                    }
                },
                details = { id -> nav.navigate("details/$id") },
                play = { id, startOver -> startActivity(PlayerActivity.intent(this, id, startOver)) },
                playAt = { id, seconds -> startActivity(PlayerActivity.intent(this, id, startOver = false, startAt = seconds)) },
                playWith = { id, startOver, audio, subtitle ->
                startActivity(PlayerActivity.intent(this, id, startOver, audio = audio, subtitle = subtitle))
            },
                switchServer = { app.switchServer() },
                logout = { app.appScope.launch { app.logout() } },
                search = { nav.navigate("search") { launchSingleTop = true } },
                myList = {
                    nav.navigate("my-list") {
                        popUpTo("home")
                        launchSingleTop = true
                    }
                },
                person = { id -> nav.navigate("person/$id") },
                collection = { id -> nav.navigate("collection/$id") },
                liveTv = {
                    nav.navigate("live-tv") {
                        popUpTo("home")
                        launchSingleTop = true
                    }
                },
                settings = { nav.navigate("settings") { launchSingleTop = true } },
                album = { id -> nav.navigate("album/$id") },
                artist = { id -> nav.navigate("artist/$id") },
                playlist = { id -> nav.navigate("playlist/$id") },
                nowPlaying = { nav.navigate("now-playing") { launchSingleTop = true } },
                audiobook = { id -> nav.navigate("audiobook/$id") { launchSingleTop = true } },
                ebook = { id -> nav.navigate("ebook/$id") { launchSingleTop = true } },
                read = { book, file -> nav.navigate("read/$book/$file") { launchSingleTop = true } },
                downloads = { nav.navigate("downloads") { launchSingleTop = true } },
                adminPanel = { startActivity(PanelActivity.intent(this)) },
                watchTogether = { id, code, position ->
                    startActivity(PlayerActivity.intent(this, id, startOver = false, startAt = position, room = code))
                },
            )
        }
        LaunchedEffect(Unit) { app.expiredServerId.value = null }
        // "Go to the start page" from the administrator's panel.
        val homeRequests by app.remote.homeRequests.collectAsState()
        var homeSeen by remember { mutableIntStateOf(homeRequests) }
        LaunchedEffect(homeRequests) {
            if (homeRequests != homeSeen) {
                homeSeen = homeRequests
                actions.home()
            }
        }
        LaunchedEffect(pendingSearch) {
            val query = pendingSearch ?: return@LaunchedEffect
            pendingSearch = null
            nav.navigate("search?q=" + android.net.Uri.encode(query)) { launchSingleTop = true }
        }
        LaunchedEffect(pendingLink) {
            val link = pendingLink ?: return@LaunchedEffect
            pendingLink = null
            val id = link.lastPathSegment?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: return@LaunchedEffect
            when (link.host) {
                "play" -> actions.play(id, false)
                "details" -> actions.details(id)
            }
        }
        LaunchedEffect(openDownloads) {
            if (openDownloads > 0) {
                openDownloads = 0
                actions.downloads()
            }
        }
        LaunchedEffect(openNowPlaying) {
            if (openNowPlaying > 0 && (app.audio.state.value.active || app.book.state.value.active)) actions.nowPlaying()
        }
        // Every page change is a chance to refresh the file marks (kept for five minutes).
        val page by nav.currentBackStackEntryAsState()
        LaunchedEffect(page, resumeTick) { app.refreshFileMarks() }
        val marks by app.fileMarks.collectAsState()
        CompositionLocalProvider(LocalFileMarks provides marks) {
            NavHost(nav, startDestination = "home") {
                composable("home") { RememberFocus { HomeScreen(app, actions, resumeTick) } }
                composable("library/{id}") { entry ->
                    RememberFocus { LibraryScreen(app, entry.arguments?.getString("id").orEmpty(), actions) }
                }
                composable("details/{id}") { entry ->
                    RememberFocus { DetailsScreen(app, entry.arguments?.getString("id").orEmpty(), actions, resumeTick) }
                }
                composable("search?q={q}", listOf(navArgument("q") { type = NavType.StringType; nullable = true })) { entry ->
                    RememberFocus { SearchScreen(app, actions, entry.arguments?.getString("q").orEmpty()) }
                }
                composable("my-list") { RememberFocus { MyListScreen(app, actions, resumeTick) } }
                composable("live-tv") { RememberFocus { LiveTvScreen(app, actions, resumeTick) } }
                composable("person/{id}") { entry -> RememberFocus { PersonScreen(app, entry.arguments?.getString("id").orEmpty(), actions) } }
                composable("collection/{id}") { entry -> RememberFocus { CollectionScreen(app, entry.arguments?.getString("id").orEmpty(), actions) } }
                composable("settings") { SettingsRoute(onBack = { nav.popBackStack() }) }
                composable("music/{id}") { entry -> MusicLibraryScreen(app, entry.arguments?.getString("id").orEmpty(), actions) }
                composable("album/{id}") { entry -> AlbumScreen(app, entry.arguments?.getString("id").orEmpty(), actions) }
                composable("artist/{id}") { entry -> ArtistScreen(app, entry.arguments?.getString("id").orEmpty(), actions) }
                composable("playlist/{id}") { entry ->
                    PlaylistScreen(app, entry.arguments?.getString("id").orEmpty(), actions, onDeleted = { nav.popBackStack() })
                }
                composable("audiobooks/{id}") { entry -> AudiobookLibraryScreen(app, entry.arguments?.getString("id").orEmpty(), actions, resumeTick) }
                composable("audiobook/{id}") { entry -> AudiobookScreen(app, entry.arguments?.getString("id").orEmpty(), actions, resumeTick) }
                composable("ebooks/{id}") { entry -> EbookLibraryScreen(app, entry.arguments?.getString("id").orEmpty(), actions, resumeTick) }
                composable("ebook/{id}") { entry -> EbookScreen(app, entry.arguments?.getString("id").orEmpty(), actions, resumeTick) }
                composable("read/{book}/{file}") { entry ->
                    ReaderScreen(app, entry.arguments?.getString("book").orEmpty(), entry.arguments?.getString("file").orEmpty(), onClose = { nav.popBackStack() })
                }
                composable("now-playing") { NowPlayingRoute(actions, onBack = { nav.popBackStack() }) }
                composable("downloads") { DownloadsScreen(app, onBack = { nav.popBackStack() }, resumeTick = resumeTick) }
            }
        }
    }

    companion object {
        /** Opens the full music player (from the playback notification). */
        const val ACTION_NOW_PLAYING = "com.lisekmovie.android.NOW_PLAYING"

        /** Opens the downloads page (from the download notification). */
        const val ACTION_DOWNLOADS = "com.lisekmovie.android.DOWNLOADS"

        /** Scheme of the links on the TV's home screen. */
        const val LINK_SCHEME = "lisekmovie"
    }
}
