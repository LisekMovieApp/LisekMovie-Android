package com.lisekmovie.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.download.Offline
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.settings.Avatar
import com.lisekmovie.android.ui.together.JoinRoomDialog
import com.lisekmovie.android.ui.together.rememberCanWatchTogether
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/** Top bar tabs that are not a library. */
object NavKey {
    const val HOME = ":home"
    const val MY_LIST = ":my_list"
    const val LIVE_TV = ":live_tv"
    const val NONE = ":none"
}

/** One entry of the top bar: a library or a page of its own. */
private data class NavEntry(val key: String, val label: String, val subtitle: String? = null, val open: () -> Unit)

/**
 * Navbar of the web panel: logo, Home, the libraries, Live TV (when the server has it)
 * and My List, then search and the account picture with its menu (downloads, settings,
 * switch server, log out). On a phone the pages are in a drawer behind the menu button.
 * [selectedKey] is a library id or a [NavKey]. The bar has no background of its own:
 * the home page lays it over the hero.
 */
@Composable
fun TopBar(
    libraries: List<Library>,
    selectedKey: String,
    nav: Nav,
    liveTv: Boolean? = null,
    modifier: Modifier = Modifier,
) {
    val showLiveTv = liveTv ?: rememberLiveTvAvailable()
    val dimens = LocalDimens.current
    val entries = buildList {
        add(NavEntry(NavKey.HOME, stringResource(R.string.nav_home), open = nav.home))
        libraries.forEach { library -> add(NavEntry(library.id, library.name, library.navSubtitle) { nav.library(library) }) }
        if (showLiveTv) add(NavEntry(NavKey.LIVE_TV, stringResource(R.string.nav_live_tv), open = nav.liveTv))
        add(NavEntry(NavKey.MY_LIST, stringResource(R.string.nav_my_list), open = nav.myList))
    }
    // A phone has no room for the tabs: they are in a drawer, as in the web panel.
    val compact = !dimens.isTv && LocalConfiguration.current.screenWidthDp < 700
    Row(
        modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else dimens.pageX, vertical = if (compact) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (compact) NavDrawerButton(entries, selectedKey)
        Image(
            painterResource(R.drawable.logo_text),
            contentDescription = "LisekMovie",
            modifier = Modifier.height(36.dp),
        )
        if (compact) Spacer(Modifier.weight(1f)) else NavTabs(entries, selectedKey, Modifier.weight(1f).padding(horizontal = 8.dp))
        IconAction(R.drawable.ic_search, stringResource(R.string.search), nav.search)
        AccountMenu(nav)
    }
}

/** The pages as tabs in one line; it scrolls sideways when they do not fit. */
@Composable
private fun NavTabs(entries: List<NavEntry>, selectedKey: String, modifier: Modifier) {
    val isTv = LocalDimens.current.isTv
    // The tabs arrive with the library list (and Live TV after a request), so this
    // waits until the selected one is there.
    val selectedIndex = entries.indexOfFirst { it.key == selectedKey }
    val tabsState = rememberLazyListState()
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) {
            val info = tabsState.layoutInfo
            val tab = info.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
            val inView = tab != null && tab.offset >= info.viewportStartOffset &&
                tab.offset + tab.size <= info.viewportEndOffset
            if (!inView) tabsState.animateScrollToItem(selectedIndex)
        }
    }
    // Opening a tab's page: the D-pad focus starts on its own tab (not on Home, the first
    // one), once per screen. Coming back, a card that had the focus gets it instead.
    val selectedFocus = remember { FocusRequester() }
    val memory = LocalFocusMemory.current
    var focusedSelected by remember { mutableStateOf(memory?.wanted != null) }
    LaunchedEffect(selectedIndex) {
        if (isTv && selectedIndex > 0 && !focusedSelected) {
            focusedSelected = runCatching { selectedFocus.requestFocus() }.isSuccess
        }
    }
    LazyRow(modifier, state = tabsState) {
        items(entries, key = { it.key }) { entry ->
            val selected = entry.key == selectedKey
            NavTab(entry.label, entry.subtitle, selected, if (selected) Modifier.focusRequester(selectedFocus) else Modifier, entry.open)
        }
    }
}

/**
 * A tab: white text, a gold line under the open page (web navbar link). A library's
 * [subtitle] follows its name, small and gold (web LibraryTitle "inline").
 */
@Composable
private fun NavTab(text: String, subtitle: String?, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .clip(Tokens.RadiusMd)
            .background(if (focused) Tokens.White10 else Color.Transparent)
            .then(if (focused) Modifier.border(2.dp, Tokens.Gold, Tokens.RadiusMd) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text,
                modifier = Modifier.alignByBaseline(),
                color = if (selected || focused) Color.White else Tokens.TextBody,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    modifier = Modifier.alignByBaseline().widthIn(max = 144.dp),
                    color = Tokens.Gold.copy(alpha = 0.7f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) Box(Modifier.matchParentSize().wrapContentHeight(Alignment.Bottom).padding(bottom = 4.dp).fillMaxWidth().height(2.dp).background(Tokens.Gold))
    }
}

/** The menu button of a phone and the drawer it opens (web mobile navbar). */
@Composable
private fun NavDrawerButton(entries: List<NavEntry>, selectedKey: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconAction(R.drawable.ic_menu, stringResource(R.string.menu_open), { open = true })
    if (!open) return
    // Slides in when opened and out before the dialog goes away.
    val shown = remember { MutableTransitionState(false) }
    var closing by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(Unit) { shown.targetState = true }
    LaunchedEffect(shown.currentState, shown.isIdle) {
        val then = closing
        if (then != null && shown.isIdle && !shown.currentState) {
            open = false
            then()
        }
    }
    fun close(then: () -> Unit = {}) {
        if (closing != null) return
        closing = then
        shown.targetState = false
    }
    Dialog(onDismissRequest = { close() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        .clickable(remember { MutableInteractionSource() }, indication = null) { close() },
                )
            }
            AnimatedVisibility(shown, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
                Column(
                    Modifier
                        .fillMaxHeight()
                        .widthIn(max = 320.dp)
                        .fillMaxWidth(0.82f)
                        .background(Tokens.SurfaceSunken)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {}
                        .safeDrawingPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.logo_text), contentDescription = null, modifier = Modifier.height(36.dp))
                        Spacer(Modifier.weight(1f))
                        IconAction(R.drawable.ic_close, stringResource(R.string.menu_close), { close() })
                    }
                    entries.forEach { entry ->
                        val selected = entry.key == selectedKey
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(Tokens.RadiusLg)
                                .background(if (selected) Tokens.White10 else Color.Transparent)
                                .clickable { if (selected) close() else close(entry.open) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.width(3.dp).fillMaxHeight().background(if (selected) Tokens.Gold else Color.Transparent))
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Text(
                                    entry.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (selected) Color.White else Tokens.TextSecondary,
                                )
                                if (entry.subtitle != null) {
                                    Text(
                                        entry.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Tokens.Gold.copy(alpha = 0.6f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The account picture and its menu (web UserMenu): who is signed in, then the account's pages. */
@Composable
private fun AccountMenu(nav: Nav) {
    val context = LocalContext.current
    val app = context.applicationContext as? LisekApp ?: return
    val session = app.session.collectAsState().value ?: return
    val account by app.account.collectAsState()
    LaunchedEffect(session.server.id) { if (app.account.value == null) runCatching { app.refreshAccount() } }
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val label = stringResource(R.string.account_menu)
    val canJoin = rememberCanWatchTogether(app)
    var joining by rememberSaveable { mutableStateOf(false) }
    if (joining) {
        JoinRoomDialog(
            app,
            onJoin = { room ->
                joining = false
                nav.watchTogether(room.itemId, room.code, room.position)
            },
            onClose = { joining = false },
        )
    }
    Box {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(if (focused) Modifier.border(2.dp, Tokens.Gold, CircleShape) else Modifier)
                .clickable(interactionSource = interaction, indication = ripple()) { open = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Avatar(session.username, account?.avatarUrl?.let(app.api::absolute), size = 32.dp)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = Tokens.SurfaceRaised,
            border = BorderStroke(1.dp, Tokens.White10),
            shape = Tokens.RadiusXl,
            modifier = Modifier.widthIn(min = 240.dp),
        ) {
            Text(
                stringResource(R.string.account_signed_in, session.username, session.server.name),
                style = MaterialTheme.typography.bodySmall,
                color = Tokens.TextMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 260.dp),
            )
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            fun pick(action: () -> Unit): () -> Unit = {
                open = false
                action()
            }
            val downloads = Offline.available(context)
            if (downloads) MenuRow(R.drawable.ic_download, stringResource(R.string.downloads_title), pick(nav.downloads), Modifier.focusRequester(first))
            if (canJoin) MenuRow(R.drawable.ic_users, stringResource(R.string.together_menu), pick { joining = true })
            MenuRow(R.drawable.ic_settings, stringResource(R.string.settings_title), pick(nav.settings), if (downloads) Modifier else Modifier.focusRequester(first))
            if (account?.isAdmin == true) MenuRow(R.drawable.ic_shield, stringResource(R.string.panel_title), pick(nav.adminPanel))
            MenuRow(R.drawable.ic_tv, stringResource(R.string.switch_server), pick(nav.switchServer))
            MenuRow(R.drawable.ic_logout, stringResource(R.string.log_out), pick(nav.logout), color = Tokens.Error)
        }
    }
}

@Composable
private fun MenuRow(@DrawableRes icon: Int, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Tokens.TextSecondary) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .background(if (focused) Tokens.White10 else Color.Transparent)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = if (focused) Tokens.Gold else color, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

/** Whether the server has live TV for this account; asked once per signed-in server. */
@Composable
private fun rememberLiveTvAvailable(): Boolean {
    val app = LocalContext.current.applicationContext as? LisekApp ?: return false
    val api = app.api
    // Per server: the answer of the previous server must not show here.
    val server = app.session.collectAsState().value?.server?.id
    val cached = LiveTvCache.value.takeIf { LiveTvCache.server == server }
    val available by produceState(cached ?: false, server) {
        if (cached == null) {
            val result = runCatching { api.liveTvAvailable() }.getOrDefault(false)
            LiveTvCache.server = server
            LiveTvCache.value = result
            value = result
        }
    }
    return available
}

private object LiveTvCache {
    var server: String? = null
    var value: Boolean? = null
}
