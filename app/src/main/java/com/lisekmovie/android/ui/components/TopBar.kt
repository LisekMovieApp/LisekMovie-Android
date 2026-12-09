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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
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
    val selectedLibraryId = selectedKey
    val dimens = LocalDimens.current
    // Opening a library: the D-pad focus starts on its own tab (not on Home, the first one),
    // once per screen, so coming back from details keeps the focus where it was.
    val selectedFocus = remember { FocusRequester() }
    var focusedSelected by rememberSaveable { mutableStateOf(false) }
    // The tabs arrive with the library list, so this waits until the selected one is there.
    val selectedShown = libraries.any { it.id == selectedLibraryId }
    LaunchedEffect(selectedLibraryId, selectedShown) {
        if (dimens.isTv && selectedShown && !focusedSelected) {
            focusedSelected = runCatching { selectedFocus.requestFocus() }.isSuccess
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = dimens.pageX, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.logo_text),
            contentDescription = "LisekMovie",
            modifier = Modifier.height(if (dimens.isTv) 44.dp else 36.dp),
        )
        LazyRow(
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { NavTab(stringResource(R.string.nav_home), selectedKey == NavKey.HOME, onClick = nav.home) }
            items(libraries, key = { it.id }) { library ->
                val selected = library.id == selectedLibraryId
                NavTab(
                    library.name,
                    selected,
                    if (selected) Modifier.focusRequester(selectedFocus) else Modifier,
                ) { nav.library(library) }
            }
            if (showLiveTv) {
                item { NavTab(stringResource(R.string.nav_live_tv), selectedKey == NavKey.LIVE_TV, onClick = nav.liveTv) }
            }
            item { NavTab(stringResource(R.string.nav_my_list), selectedKey == NavKey.MY_LIST, onClick = nav.myList) }
        }
        IconAction(R.drawable.ic_search, stringResource(R.string.search), nav.search)
        IconAction(R.drawable.ic_tune, stringResource(R.string.settings_title), nav.settings)
        IconAction(R.drawable.ic_tv, stringResource(R.string.switch_server), nav.switchServer)
        IconAction(R.drawable.ic_logout, stringResource(R.string.log_out), nav.logout)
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
    val cached = LiveTvCache.value.takeIf { LiveTvCache.api === api }
    val available by produceState(cached ?: false, api) {
        if (cached == null) {
            val result = runCatching { api.liveTvAvailable() }.getOrDefault(false)
            LiveTvCache.api = api
            LiveTvCache.value = result
            value = result
        }
    }
    return available
}

private object LiveTvCache {
    var api: Any? = null
    var value: Boolean? = null
}
