package com.lisekmovie.android.ui.home

import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.HomeFeed
import com.lisekmovie.android.data.MediaItem
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.delay

/** How many titles the hero shows in turn, and for how long each (web HeroBanner). */
private const val HERO_ITEMS = 5
private const val HERO_ROTATE_MS = 9_000L

/** The feed's hero first, then distinct recommended, popular and recent titles. */
internal fun heroItems(feed: HomeFeed): List<MediaItem> =
    sequenceOf(listOfNotNull(feed.hero), feed.recommended, feed.popular, feed.recentlyAdded).flatten()
        .filterNot { it.isCollection }
        .distinctBy { it.id }
        .take(HERO_ITEMS)
        .toList()

/**
 * HeroBanner of the web panel: a few titles in turn with a cross-fade, each with its
 * backdrop, logo or title, year and type, overview, Play and More info. It turns by
 * itself every 9 s. A swipe or a dot shows another title. It stops with the pause
 * button, and while a dot has the remote's focus; any key starts the 9 s again, so a
 * title does not change as the viewer picks it.
 */
@Composable
internal fun Hero(
    app: LisekApp,
    slides: List<MediaItem>,
    playFocus: FocusRequester,
    infoFocus: FocusRequester,
    statusBar: Dp,
    onPlay: (MediaItem) -> Unit,
    onInfo: (MediaItem) -> Unit,
) {
    val dimens = LocalDimens.current
    val screen = LocalConfiguration.current
    val landscape = screen.screenWidthDp > screen.screenHeightDp
    val height = when {
        dimens.isTv -> 400.dp
        // Shorter than the screen, so the first row shows under it.
        landscape -> (screen.screenHeightDp * 0.9f).coerceAtLeast(300f).dp
        // Reserve space for the first row and for the gap below the banner.
        else -> (screen.screenHeightDp * 0.78f - 112f).coerceIn(420f, 690f).dp
    } + statusBar

    var index by rememberSaveable { mutableIntStateOf(0) }
    var stopped by rememberSaveable { mutableStateOf(false) }
    var dotsFocused by remember { mutableStateOf(false) }
    var infoFocused by remember { mutableStateOf(false) }
    var touched by remember { mutableIntStateOf(0) }
    val current = index.coerceIn(slides.indices)
    fun show(i: Int) {
        index = (i + slides.size) % slides.size
        touched++
        stopped = true
    }
    val context = LocalContext.current
    val animations = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    // Keep the selected film stable while a TV viewer decides whether to open it.
    val browsing = dotsFocused || (dimens.isTv && infoFocused)
    LaunchedEffect(current, touched, stopped, browsing, resumed, slides.size) {
        if (slides.size < 2 || stopped || browsing || !resumed || !animations) return@LaunchedEffect
        delay(HERO_ROTATE_MS)
        index = (current + 1) % slides.size
    }
    val swipe = with(LocalDensity.current) { 48.dp.toPx() }
    var dragged by remember { mutableFloatStateOf(0f) }

    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .onPreviewKeyEvent {
                touched++
                false
            }
            .draggable(
                rememberDraggableState { dragged += it },
                Orientation.Horizontal,
                enabled = slides.size > 1,
                onDragStarted = { dragged = 0f },
                onDragStopped = { if (dragged < -swipe) show(current + 1) else if (dragged > swipe) show(current - 1) },
            ),
    ) {
        Crossfade(slides[current], animationSpec = tween(900), label = "hero") { slide ->
            AsyncImage(
                model = app.api.absolute(slide.backdropUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment(0f, -0.5f),
                modifier = Modifier.fillMaxSize().background(Tokens.Surface),
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xBF000000), 0.3f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xD9000000), 0.5f to Color(0x59000000), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 0.75f to Color(0x99000000), 1f to Tokens.Base)))
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = dimens.pageX, vertical = 16.dp)
                .widthIn(max = 560.dp),
        ) {
            Crossfade(slides[current], animationSpec = tween(400), label = "heroText") { slide ->
                HeroText(app, slide, compact = landscape && !dimens.isTv)
            }
            Spacer(Modifier.height(14.dp))
            // The largest text of a phone does not fit both in one line.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HeroButton(stringResource(R.string.play), R.drawable.ic_play, true, { onPlay(slides[current]) }, Modifier.focusRequester(playFocus))
                HeroButton(
                    stringResource(R.string.more_info), R.drawable.ic_info, false,
                    { onInfo(slides[current]) },
                    Modifier.focusRequester(infoFocus).onFocusChanged { infoFocused = it.isFocused },
                )
            }
        }
        if (slides.size > 1) {
            // Phones: top right under the bar, clear of the buttons; wide screens: bottom right.
            val place = if (landscape) {
                Modifier.align(Alignment.BottomEnd).padding(end = dimens.pageX, bottom = 18.dp)
            } else {
                Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = statusBar + 56.dp)
            }
            Row(place.onFocusChanged { dotsFocused = it.hasFocus }, verticalAlignment = Alignment.CenterVertically) {
                HeroPause(stopped) { stopped = !stopped }
                slides.forEachIndexed { i, slide ->
                    HeroDot(i == current, stringResource(R.string.hero_show, slide.title)) { show(i) }
                }
            }
        }
    }
}

@Composable
private fun HeroText(app: LisekApp, item: MediaItem, compact: Boolean) {
    val isTv = LocalDimens.current.isTv
    Column {
        var noLogo by remember(item.id) { mutableStateOf(item.logoUrl.isBlank()) }
        if (!noLogo) {
            AsyncImage(
                model = app.api.absolute(item.logoUrl),
                contentDescription = item.title,
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomStart,
                onError = { noLogo = true },
                modifier = Modifier.height(if (isTv) 96.dp else if (compact) 56.dp else 84.dp).widthIn(max = 300.dp),
            )
        } else {
            Text(
                item.title,
                fontSize = if (compact) 28.sp else 36.sp,
                lineHeight = if (compact) 30.sp else 38.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        val kind = stringResource(if (item.isSeries) R.string.type_series else R.string.type_movie)
        Text(
            listOfNotNull(item.year?.toString(), kind).joinToString(" · "),
            color = Tokens.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        item.overview?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                it,
                color = Tokens.TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (compact) 2 else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Gold Play or see-through grey button of the hero; white ring and a small zoom with the focus. */
@Composable
private fun HeroButton(text: String, @DrawableRes icon: Int, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "heroButton")
    val content = if (primary) Tokens.OnGold else Color.White
    Row(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(Tokens.RadiusMd)
            .background(if (primary) Tokens.Gold else Color.White.copy(alpha = if (focused) 0.35f else 0.2f))
            .then(if (focused) Modifier.border(2.dp, Color.White, Tokens.RadiusMd) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        Text(text, color = content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun HeroPause(stopped: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier.size(44.dp).clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .background(Color(0x66000000), CircleShape)
                .border(if (focused) 2.dp else 1.dp, if (focused) Tokens.Gold else Color.White.copy(alpha = 0.3f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (stopped) R.drawable.ic_play else R.drawable.ic_pause),
                contentDescription = stringResource(if (stopped) R.string.hero_resume else R.string.hero_pause),
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * A dot with a finger-sized touch area. With a remote OK shows its title: if the focus did,
 * the way back to Play over the other dots would change the title again.
 */
@Composable
private fun HeroDot(selected: Boolean, label: String, onShow: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val width by animateDpAsState(if (selected) 32.dp else 12.dp, label = "dot")
    Box(
        Modifier
            .clickable(interactionSource = interaction, indication = null, onClick = onShow)
            .semantics { contentDescription = label }
            .height(44.dp)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(width)
                .height(if (focused) 9.dp else 6.dp)
                .background(if (selected) Tokens.Gold else Color.White.copy(alpha = 0.4f), CircleShape)
                .then(if (focused) Modifier.border(1.5.dp, Color.White, CircleShape) else Modifier),
        )
    }
}
