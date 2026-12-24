package com.lisekmovie.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import coil3.compose.AsyncImage
import com.lisekmovie.android.R
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/**
 * Clickable card with the web panel's focus look: gold ring and a small zoom
 * when focused (D-pad on TV, keyboard on phones), ripple on touch.
 */
@Composable
fun Modifier.focusCard(
    onClick: () -> Unit,
    shape: Shape = Tokens.RadiusMd,
    focusScale: Float = 1.05f,
    ring: Color = Tokens.Gold,
    /** Tells the card apart in its row; with it the card takes the focus back (see [RememberFocus]). */
    focusId: String? = null,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) focusScale else 1f, tween(200), label = "focusScale")
    return this
        .returnFocus(focusId)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(if (focused) Modifier.border(3.dp, ring, shape) else Modifier)
        .clip(shape)
        .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
}

/** Primary (gold) or secondary (outlined) button, as in the web panel. */
@Composable
fun LisekButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val background = when {
        !primary -> if (focused) Tokens.White10 else Color.Transparent
        focused -> Tokens.GoldDim
        else -> Tokens.Gold
    }
    val content = if (primary) Tokens.OnGold else Tokens.TextBody
    val border = when {
        focused -> Tokens.Gold
        primary -> Color.Transparent
        else -> Tokens.Border
    }
    Row(
        modifier = modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .clip(Tokens.RadiusMd)
            .background(background)
            .border(if (focused) 2.dp else 1.dp, border, Tokens.RadiusMd)
            .clickable(enabled = enabled, interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = content, style = MaterialTheme.typography.labelLarge)
    }
}

/** Round icon button (navbar style): hover/focus fill `white/10` and a gold icon; gold too when [on]. */
@Composable
fun IconAction(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    on: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(50))
            .background(if (focused) Tokens.White10 else Color.Transparent)
            .then(if (focused) Modifier.border(2.dp, Tokens.Gold, RoundedCornerShape(50)) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = if (focused || on) Tokens.Gold else Tokens.TextSecondary,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** Poster 2:3 with the title under it (PosterCard in the web panel). */
@Composable
fun PosterCard(
    imageUrl: String?,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = LocalDimens.current.posterWidth,
    badge: String? = null,
    itemId: String? = null,
) {
    Column(if (width != null) modifier.width(width) else modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .focusCard(onClick, focusId = itemId)
                .background(Tokens.Surface),
        ) {
            AsyncImage(
                model = imageUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (badge != null) Badge(badge, Modifier.align(Alignment.TopStart).padding(6.dp))
            LocalFileMarks.current.of(itemId)?.let { FileChip(it, Modifier.align(Alignment.TopEnd).padding(6.dp)) }
        }
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Tokens.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Tokens.TextSubtle, maxLines = 1)
        }
    }
}

/**
 * 16:9 card of the web rows: picture, bottom gradient, title and caption on it, an
 * optional [badge], and progress along the bottom edge. A picture that does not load
 * leaves the title on the card's colour.
 */
@Composable
fun LandscapeCard(
    imageUrl: String?,
    title: String,
    caption: String?,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = LocalDimens.current.landscapeWidth,
    badge: String? = null,
    itemId: String? = null,
) {
    Box(
        (if (width != null) modifier.width(width) else modifier.fillMaxWidth())
            .aspectRatio(16f / 9f)
            .focusCard(onClick, focusId = itemId ?: title)
            .background(Tokens.Surface),
    ) {
        AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color(0xD9000000))),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Tokens.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall, color = Tokens.TextBody, maxLines = 1)
        }
        if (badge != null) Badge(badge, Modifier.align(Alignment.TopStart).padding(6.dp))
        LocalFileMarks.current.of(itemId)?.let { FileChip(it, Modifier.align(Alignment.TopEnd).padding(6.dp)) }
        if (progress != null) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
    }
}

/** 4 dp progress bar: `white/25` track, gold fill. */
@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .background(Tokens.White25),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(4.dp)
                .background(Tokens.Gold),
        )
    }
}

/** Gold badge (`NEW`, `Nowy sezon`...). */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .clip(Tokens.RadiusSm)
            .background(Tokens.Gold)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = Tokens.OnGold,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
    )
}

/** Top 10 card: poster with the gold outlined numeral overlapping on the left. */
@Composable
fun Top10Card(rank: Int, imageUrl: String?, title: String, itemId: String? = null, onClick: () -> Unit) {
    val poster = LocalDimens.current.posterWidth
    Box(Modifier.width(poster + 44.dp)) {
        Text(
            rank.toString(),
            modifier = Modifier.align(Alignment.BottomStart).offset(y = 12.dp),
            style = TextStyle(
                fontSize = 104.sp,
                fontWeight = FontWeight.Black,
                color = Tokens.Gold,
                drawStyle = Stroke(width = 6f),
            ),
        )
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .width(poster)
                .aspectRatio(2f / 3f)
                .focusCard(onClick, focusScale = 1.04f, focusId = itemId)
                .background(Tokens.Surface),
        ) {
            AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            LocalFileMarks.current.of(itemId)?.let { FileChip(it, Modifier.align(Alignment.TopEnd).padding(6.dp)) }
        }
    }
}

/** Portrait photo 2:3 with the name and a role under it; initials without a photo (web PersonCard). */
@Composable
fun PersonCard(imageUrl: String?, name: String, role: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.width(if (LocalDimens.current.isTv) 116.dp else 104.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .focusCard(onClick, focusId = "$name/$role")
                .background(Tokens.Surface),
            contentAlignment = Alignment.Center,
        ) {
            Text(initials(name), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Tokens.TextSubtle)
            AsyncImage(model = imageUrl, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Tokens.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (!role.isNullOrBlank()) {
            Text(role, style = MaterialTheme.typography.bodySmall, color = Tokens.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** First letters of the first and the last word: "Jessica Chastain" is "JC". */
internal fun initials(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return (words.take(1) + words.drop(1).takeLast(1)).joinToString("") { it.take(1) }.uppercase()
}

/**
 * Grows the content upwards under the status bar by [top], so a page's picture reaches
 * the top edge of the screen although the app keeps its pages inside the safe area.
 */
fun Modifier.bleedTop(top: Dp): Modifier = layout { measurable, constraints ->
    val extra = top.roundToPx()
    if (!constraints.hasBoundedHeight || extra == 0) {
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    } else {
        val height = constraints.maxHeight + extra
        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(placeable.width, constraints.maxHeight) { placeable.place(0, -extra) }
    }
}

/** Lets a row inside a padded page reach the page's edges, so a focused card is not cut at its sides. */
fun Modifier.bleedSides(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx()
    val width = constraints.maxWidth + 2 * extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/** Focus anywhere inside scrolls all of this into view, so moving within it does not move the page. */
fun Modifier.showWhole(): Modifier = this then ShowWholeElement

private data object ShowWholeElement : ModifierNodeElement<ShowWholeNode>() {
    override fun create() = ShowWholeNode()
    override fun update(node: ShowWholeNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "showWhole"
    }
}

private class ShowWholeNode : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        bringIntoView { Rect(Offset.Zero, requireLayoutCoordinates().size.toSize()) }
    }
}

/** Height of the status bar; 0 on a TV. */
@Composable
fun statusBarHeight(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** Pill toggle (filters, letters, track choices): white when selected, as in the web panel. */
@Composable
fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Text(
        text,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else if (focused) Tokens.White25 else Tokens.White10)
            .then(if (focused) Modifier.border(2.dp, Tokens.Gold, RoundedCornerShape(50)) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        color = if (selected) Color.Black else Tokens.TextBody,
        style = MaterialTheme.typography.labelLarge,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A titled horizontal row (MediaRow / Carousel in the web panel). */
@Composable
fun MediaRow(title: String, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    val dimens = LocalDimens.current
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = Tokens.TextPrimary,
            modifier = Modifier.padding(horizontal = dimens.pageX, vertical = 8.dp),
        )
        CompositionLocalProvider(LocalRowKey provides title) {
            LazyRow(
                state = state,
                contentPadding = PaddingValues(horizontal = dimens.pageX, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(if (dimens.isTv) 16.dp else 8.dp),
                content = content,
            )
        }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Tokens.Gold)
    }
}

@Composable
fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onServers: (() -> Unit)? = null,
    onDownloads: (() -> Unit)? = null,
) {
    // With a remote: OK tries again at once.
    val retryFocus = remember { FocusRequester() }
    val isTv = LocalDimens.current.isTv
    LaunchedEffect(Unit) { if (isTv) runCatching { retryFocus.requestFocus() } }
    Column(
        modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(message, color = Tokens.Error, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LisekButton(stringResource(R.string.retry), onRetry, Modifier.focusRequester(retryFocus), primary = false, icon = R.drawable.ic_refresh)
            // A server problem the user fixes on the server list (a changed certificate).
            if (onServers != null) LisekButton(stringResource(R.string.switch_server), onServers, primary = false)
        }
        if (onDownloads != null) {
            Spacer(Modifier.height(12.dp))
            LisekButton(stringResource(R.string.downloads_title), onDownloads, icon = R.drawable.ic_download)
        }
    }
}

/** Width of a label column that grows with the phone's text size, so long words are not broken. */
@Composable
fun labelWidth(normal: Dp): Dp = normal * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
