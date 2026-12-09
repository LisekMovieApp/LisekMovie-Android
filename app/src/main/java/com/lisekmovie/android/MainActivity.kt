package com.lisekmovie.android

import com.lisekmovie.android.data.AppLanguage
import androidx.lifecycle.lifecycleScope
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import com.lisekmovie.android.ui.settings.SettingsScreen
import com.lisekmovie.android.ui.settings.UpdateBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lisekmovie.android.data.Capabilities
import com.lisekmovie.android.player.PlayerActivity
import com.lisekmovie.android.ui.browse.CollectionScreen
import com.lisekmovie.android.ui.browse.LiveTvScreen
import com.lisekmovie.android.ui.browse.MyListScreen
import com.lisekmovie.android.ui.browse.PersonScreen
import com.lisekmovie.android.ui.browse.SearchScreen
import com.lisekmovie.android.ui.details.DetailsScreen
import com.lisekmovie.android.ui.home.HomeScreen
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.library.LibraryScreen
import com.lisekmovie.android.ui.servers.EditServerScreen
import com.lisekmovie.android.ui.servers.LoginScreen
import com.lisekmovie.android.ui.servers.ServersScreen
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
    }
    private val app get() = application as LisekApp

    /** Bumped when coming back from the player, so screens refresh progress. */
    private var resumeTick by mutableIntStateOf(0)

    /** The settings page is open: the update bar stays hidden there. */
    private var settingsOpen by mutableStateOf(false)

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
                    // The settings page shows the update state itself, as "about" does on desktop.
                    if (!settingsOpen) UpdateBar(app.updater, Modifier.align(Alignment.BottomCenter))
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
        NavHost(nav, startDestination = start) {
            composable("servers") {
                ServersScreen(
                    app = app,
                    onAdd = { nav.navigate("edit") },
                    onEdit = { id -> nav.navigate("edit?id=$id") },
                    onLogin = { id -> nav.navigate("login/$id") },
                    onSettings = { nav.navigate("settings") { launchSingleTop = true } },
                )
            }
            composable("settings") { SettingsRoute(onBack = { nav.popBackStack() }) }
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
                    nav.navigate("library/${library.id}") {
                        popUpTo("home")
                        launchSingleTop = true
                    }
                },
                details = { id -> nav.navigate("details/$id") },
                play = { id, startOver -> startActivity(PlayerActivity.intent(this, id, startOver)) },
                playAt = { id, seconds -> startActivity(PlayerActivity.intent(this, id, startOver = false, startAt = seconds)) },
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
            )
        }
        LaunchedEffect(Unit) { app.expiredServerId.value = null }
        NavHost(nav, startDestination = "home") {
            composable("home") { HomeScreen(app, actions, resumeTick) }
            composable("library/{id}") { entry ->
                LibraryScreen(app, entry.arguments?.getString("id").orEmpty(), actions)
            }
            composable("details/{id}") { entry ->
                DetailsScreen(app, entry.arguments?.getString("id").orEmpty(), actions, resumeTick)
            }
            composable("search") { SearchScreen(app, actions) }
            composable("my-list") { MyListScreen(app, actions, resumeTick) }
            composable("live-tv") { LiveTvScreen(app, actions, resumeTick) }
            composable("person/{id}") { entry -> PersonScreen(app, entry.arguments?.getString("id").orEmpty(), actions) }
            composable("collection/{id}") { entry -> CollectionScreen(app, entry.arguments?.getString("id").orEmpty(), actions) }
            composable("settings") { SettingsRoute(onBack = { nav.popBackStack() }) }
        }
    }
}
