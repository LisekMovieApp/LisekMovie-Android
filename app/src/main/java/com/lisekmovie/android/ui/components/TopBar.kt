package com.lisekmovie.android.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.R
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.data.Library
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/** Top bar tabs that are not a library. */
object NavKey {
    const val HOME = ":home"
    const val MY_LIST = ":my_list"
    const val LIVE_TV = ":live_tv"
    const val NONE = ":none"
}

/**
 * Navbar of the web panel: logo, Home, the video libraries, Live TV (when the
 * server has it) and My List as tabs, then search, settings, "switch server" and "log out".
 * Tabs scroll sideways on narrow screens. [selectedKey] is a library id or a [NavKey].
 */
@Composable
fun TopBar(
    libraries: List<Library>,
    selectedKey: String,
    nav: Nav,
    liveTv: Boolean? = null,
) {
    val showLiveTv = liveTv ?: rememberLiveTvAvailable()
    val dimens = LocalDimens.current
    // Tab order: Home, the libraries, Live TV (when shown), My List.
    val tabKeys = buildList {
        add(NavKey.HOME)
        libraries.forEach { add(it.id) }
        if (showLiveTv) add(NavKey.LIVE_TV)
        add(NavKey.MY_LIST)
    }
    // The tabs arrive with the library list (and Live TV after a request), so this
    // waits until the selected one is there.
    val selectedIndex = tabKeys.indexOf(selectedKey)
    val tabsState = rememberLazyListState()
    // On a narrow screen the selected tab can be off to the right (Live TV, My List,
    // a late library): scroll it into view.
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
    // one), once per screen, so coming back from details keeps the focus where it was.
    val selectedFocus = remember { FocusRequester() }
    var focusedSelected by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selectedIndex) {
        if (dimens.isTv && selectedIndex > 0 && !focusedSelected) {
            focusedSelected = runCatching { selectedFocus.requestFocus() }.isSuccess
        }
    }
    fun focusIf(key: String) = if (key == selectedKey) Modifier.focusRequester(selectedFocus) else Modifier
    val tabs = @Composable { m: Modifier ->
        LazyRow(
            modifier = m,
            state = tabsState,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = NavKey.HOME) { NavTab(stringResource(R.string.nav_home), selectedKey == NavKey.HOME, onClick = nav.home) }
            items(libraries, key = { it.id }) { library ->
                NavTab(library.name, library.id == selectedKey, focusIf(library.id)) { nav.library(library) }
            }
            if (showLiveTv) {
                item(key = NavKey.LIVE_TV) {
                    NavTab(
                        stringResource(R.string.nav_live_tv),
                        selectedKey == NavKey.LIVE_TV,
                        focusIf(NavKey.LIVE_TV),
                        onClick = nav.liveTv,
                    )
                }
            }
            item(key = NavKey.MY_LIST) {
                NavTab(
                    stringResource(R.string.nav_my_list),
                    selectedKey == NavKey.MY_LIST,
                    focusIf(NavKey.MY_LIST),
                    onClick = nav.myList,
                )
            }
        }
    }
    // A phone has no room for the tabs beside the logo and the icons: they get a row
    // of their own below (the web panel's mobile navbar does the same).
    val compact = !dimens.isTv && LocalConfiguration.current.screenWidthDp < 600
    Column(Modifier.fillMaxWidth().padding(horizontal = dimens.pageX, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painterResource(R.drawable.logo_text),
                contentDescription = "LisekMovie",
                modifier = Modifier.height(if (dimens.isTv) 44.dp else 36.dp),
            )
            if (compact) Spacer(Modifier.weight(1f)) else tabs(Modifier.weight(1f).padding(horizontal = 8.dp))
            IconAction(R.drawable.ic_search, stringResource(R.string.search), nav.search)
            if (!dimens.isTv && com.lisekmovie.android.download.Offline.available(LocalContext.current)) {
                IconAction(R.drawable.ic_download, stringResource(R.string.downloads_title), nav.downloads)
            }
            IconAction(R.drawable.ic_tune, stringResource(R.string.settings_title), nav.settings)
            IconAction(R.drawable.ic_tv, stringResource(R.string.switch_server), nav.switchServer)
            IconAction(R.drawable.ic_logout, stringResource(R.string.log_out), nav.logout)
        }
        if (compact) tabs(Modifier.fillMaxWidth().padding(top = 4.dp))
    }
}
@Composable
private fun NavTab(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Text(
        text,
        modifier = modifier
            .clip(Tokens.RadiusMd)
            .background(if (focused) Tokens.White10 else Color.Transparent)
            .then(if (focused) Modifier.border(2.dp, Tokens.Gold, Tokens.RadiusMd) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        color = if (selected || focused) Tokens.Gold else Tokens.TextSecondary,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
    )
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
