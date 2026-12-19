package com.lisekmovie.android.ui.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design tokens of the web panel (LisekMovie-Desktop docs/DESIGN_TOKENS.md).
 * Views take colours, radii and sizes only from here.
 */
object Tokens {
    // Brand
    val Base = Color(0xFF000000)
    val Surface = Color(0xFF1A1A1A)
    val Gold = Color(0xFFBDA24D)
    val GoldDim = Color(0xFF8A7638)

    // Text (Tailwind neutral)
    val TextPrimary = Color(0xFFF5F5F5)
    val TextSecondary = Color(0xFFE5E5E5)
    val TextBody = Color(0xFFD4D4D4)
    val TextMuted = Color(0xFFA1A1A1)
    val TextSubtle = Color(0xFF737373)
    val OnGold = Color(0xFF000000)

    // Lines and neutral surfaces
    val Border = Color(0xFF404040)
    val SurfaceRaised = Color(0xFF171717)
    val SurfaceSunken = Color(0xFF0A0A0A)
    val White10 = Color(0x1AFFFFFF)
    val White25 = Color(0x40FFFFFF)

    // States
    val Error = Color(0xFFFF6467)
    val Success = Color(0xFF00D492)
    val Warning = Color(0xFFFFB900)

    // Radii
    val RadiusSm = RoundedCornerShape(4.dp)
    val RadiusMd = RoundedCornerShape(6.dp)
    val RadiusLg = RoundedCornerShape(8.dp)
    val RadiusXl = RoundedCornerShape(12.dp)
}

/** Sizes that differ between a phone and a TV ("10-foot UI"). */
data class Dimens(
    val isTv: Boolean,
    /** Side padding of pages and rows; on TV also the overscan-safe margin. */
    val pageX: androidx.compose.ui.unit.Dp,
    val pageY: androidx.compose.ui.unit.Dp,
    val posterWidth: androidx.compose.ui.unit.Dp,
    val landscapeWidth: androidx.compose.ui.unit.Dp,
    val rowGap: androidx.compose.ui.unit.Dp,
) {
    val pagePadding get() = PaddingValues(horizontal = pageX, vertical = pageY)
}

val PhoneDimens = Dimens(isTv = false, pageX = 16.dp, pageY = 8.dp, posterWidth = 112.dp, landscapeWidth = 186.dp, rowGap = 24.dp)

// TV: 5 % overscan margins (48 dp x 27 dp on a 960 x 540 dp screen).
val TvDimens = Dimens(isTv = true, pageX = 48.dp, pageY = 27.dp, posterWidth = 128.dp, landscapeWidth = 240.dp, rowGap = 28.dp)

val LocalDimens = staticCompositionLocalOf { PhoneDimens }

private val LisekColors = darkColorScheme(
    primary = Tokens.Gold,
    onPrimary = Tokens.OnGold,
    secondary = Tokens.GoldDim,
    onSecondary = Tokens.OnGold,
    background = Tokens.Base,
    onBackground = Tokens.TextPrimary,
    surface = Tokens.Surface,
    onSurface = Tokens.TextPrimary,
    surfaceVariant = Tokens.SurfaceRaised,
    onSurfaceVariant = Tokens.TextMuted,
    outline = Tokens.Border,
    error = Tokens.Error,
)

// System sans-serif (Roboto), as the web panel uses the system UI font. No fonts are downloaded.
private val LisekType = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun LisekTheme(isTv: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDimens provides if (isTv) TvDimens else PhoneDimens) {
        MaterialTheme(colorScheme = LisekColors, typography = LisekType, content = content)
    }
}
