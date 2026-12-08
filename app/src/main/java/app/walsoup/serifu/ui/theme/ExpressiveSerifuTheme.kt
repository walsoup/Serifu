package app.walsoup.serifu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * M3 Expressive foundation for the Serifu rebuild (additive scaffold).
 *
 * Carries the Hanko palette — paper #F3EEE3, ink #16140F, hanko red #C8322B — as a complete
 * Material 3 color system (light + dark), shape scale, and type scale. Role values reuse the
 * [app.walsoup.serifu.ui.design.LightPalette] / [app.walsoup.serifu.ui.design.DarkPalette] hexes,
 * so this theme and the current Linen-backed [SerifuTheme] agree on every shared token.
 *
 * This file references [LoadingIndicator], which ships only in material3 1.6.0-alpha02 (the
 * stable 1.4.0 artifact has no LoadingIndicator implementation), so compiling this file proves
 * the Expressive alpha is on the classpath. The existing [SerifuTheme] is untouched; later
 * slices migrate screens onto [ExpressiveSerifuTheme].
 */

// Hanko anchors.
private val Paper = Color(0xFFF3EEE3)
private val Ink = Color(0xFF16140F)
private val HankoRed = Color(0xFFC8322B)

// Dark-theme red for text and fills on ink ground (DarkPalette.primaryText).
private val BrightHanko = Color(0xFFE0564C)

// Interpolated tints for M3 container and fixed roles (no Hanko token covers these).
private val PaleHanko = Color(0xFFF2D8D5)
private val MidHanko = Color(0xFFE2A5A0)
private val DeepHanko = Color(0xFF571511)
private val PalePine = Color(0xFFD3E9D8)
private val MidPine = Color(0xFFA9D3B4)
private val DeepPine = Color(0xFF0F3A21)

/** Light Hanko scheme. Vermilion marks blockers, so error roles reuse the primary ramp. */
val SerifuExpressiveLightScheme: ColorScheme = lightColorScheme(
    primary = HankoRed,
    onPrimary = Paper,
    primaryContainer = PaleHanko,
    onPrimaryContainer = DeepHanko,
    inversePrimary = BrightHanko,
    secondary = Color(0xFF6B6558),
    onSecondary = Paper,
    secondaryContainer = Color(0xFFE4DDD0),
    onSecondaryContainer = Ink,
    tertiary = Color(0xFF1B7A45),
    onTertiary = Paper,
    tertiaryContainer = PalePine,
    onTertiaryContainer = DeepPine,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE4DDD0),
    onSurfaceVariant = Color(0xFF6B6558),
    surfaceTint = HankoRed,
    inverseSurface = Ink,
    inverseOnSurface = Paper,
    error = HankoRed,
    onError = Paper,
    errorContainer = PaleHanko,
    onErrorContainer = DeepHanko,
    outline = Color(0xFF8A8171),
    outlineVariant = Color(0xFFDDD5C5),
    scrim = Ink,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainer = Paper,
    surfaceContainerHigh = Color(0xFFECE5D6),
    surfaceContainerHighest = Color(0xFFE4DDD0),
    surfaceContainerLow = Color(0xFFFDF7F0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE4DDD0),
    primaryFixed = PaleHanko,
    primaryFixedDim = MidHanko,
    onPrimaryFixed = DeepHanko,
    onPrimaryFixedVariant = HankoRed,
    secondaryFixed = Color(0xFFECE5D6),
    secondaryFixedDim = Color(0xFFE4DDD0),
    onSecondaryFixed = Ink,
    onSecondaryFixedVariant = Color(0xFF6B6558),
    tertiaryFixed = PalePine,
    tertiaryFixedDim = MidPine,
    onTertiaryFixed = DeepPine,
    onTertiaryFixedVariant = Color(0xFF1B7A45),
)

/** Dark Hanko scheme. Ground and ink invert; fills keep their light-theme tokens. */
val SerifuExpressiveDarkScheme: ColorScheme = darkColorScheme(
    primary = BrightHanko,
    onPrimary = Ink,
    primaryContainer = DeepHanko,
    onPrimaryContainer = PaleHanko,
    inversePrimary = HankoRed,
    secondary = Color(0xFF998F80),
    onSecondary = Ink,
    secondaryContainer = Color(0xFF2E2A22),
    onSecondaryContainer = Paper,
    tertiary = Color(0xFF8ED0A6),
    onTertiary = Ink,
    tertiaryContainer = DeepPine,
    onTertiaryContainer = PalePine,
    background = Ink,
    onBackground = Paper,
    surface = Ink,
    onSurface = Paper,
    surfaceVariant = Color(0xFF2E2A22),
    onSurfaceVariant = Color(0xFF998F80),
    surfaceTint = BrightHanko,
    inverseSurface = Paper,
    inverseOnSurface = Ink,
    error = BrightHanko,
    onError = Ink,
    errorContainer = DeepHanko,
    onErrorContainer = PaleHanko,
    outline = Color(0xFF888070),
    outlineVariant = Color(0xFF2A261E),
    scrim = Ink,
    surfaceBright = Color(0xFF2E2A22),
    surfaceContainer = Color(0xFF221A17),
    surfaceContainerHigh = Color(0xFF2A261E),
    surfaceContainerHighest = Color(0xFF2E2A22),
    surfaceContainerLow = Color(0xFF1E1B15),
    surfaceContainerLowest = Ink,
    surfaceDim = Ink,
    primaryFixed = PaleHanko,
    primaryFixedDim = MidHanko,
    onPrimaryFixed = DeepHanko,
    onPrimaryFixedVariant = HankoRed,
    secondaryFixed = Color(0xFFECE5D6),
    secondaryFixedDim = Color(0xFFE4DDD0),
    onSecondaryFixed = Ink,
    onSecondaryFixedVariant = Color(0xFF6B6558),
    tertiaryFixed = PalePine,
    tertiaryFixedDim = MidPine,
    onTertiaryFixed = DeepPine,
    onTertiaryFixedVariant = Color(0xFF1B7A45),
)

/** Hanko radii (tag 6, control 14, surface 16) on the M3 Expressive shape scale. */
val SerifuExpressiveShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    largeIncreased = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
    // Serifu pills use 100% corners; the M3 full shape is their equivalent.
    full = CircleShape,
    none = RectangleShape,
)

/**
 * Hanko type on the M3 scale: Dela Gothic One display faces ([DelaGothicOne]), system sans body.
 * Emphasized styles take the display face at headline/title sizes and SemiBold at body/label
 * sizes, where the display face would hurt legibility. Sizes follow Serifu Type (hero 52,
 * brand 28, title 22, headline 20, body 15, caption 12, overline 11); in-between steps are
 * interpolated to fill the M3 slots.
 */
val SerifuExpressiveTypography: Typography = run {
    val sans = FontFamily.SansSerif
    val displayLarge = TextStyle(fontFamily = DelaGothicOne, fontSize = 52.sp, lineHeight = 56.sp)
    val displayMedium = TextStyle(fontFamily = DelaGothicOne, fontSize = 40.sp, lineHeight = 44.sp)
    val displaySmall = TextStyle(
        fontFamily = DelaGothicOne,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.8).sp,
    )
    val headlineLarge = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 27.sp,
    )
    val headlineMedium = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
    )
    val headlineSmall = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    )
    val titleLarge = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
    )
    val titleMedium = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    )
    val titleSmall = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
    )
    val bodyLarge = TextStyle(fontFamily = sans, fontSize = 15.sp, lineHeight = 21.sp)
    val bodyMedium = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp)
    val bodySmall = TextStyle(fontFamily = sans, fontSize = 12.sp, lineHeight = 17.sp)
    val labelLarge = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
    val labelMedium = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
    val labelSmall = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.8.sp,
    )
    Typography(
        displayLarge = displayLarge,
        displayMedium = displayMedium,
        displaySmall = displaySmall,
        headlineLarge = headlineLarge,
        headlineMedium = headlineMedium,
        headlineSmall = headlineSmall,
        titleLarge = titleLarge,
        titleMedium = titleMedium,
        titleSmall = titleSmall,
        bodyLarge = bodyLarge,
        bodyMedium = bodyMedium,
        bodySmall = bodySmall,
        labelLarge = labelLarge,
        labelMedium = labelMedium,
        labelSmall = labelSmall,
        displayLargeEmphasized = displayLarge,
        displayMediumEmphasized = displayMedium,
        displaySmallEmphasized = displaySmall,
        headlineLargeEmphasized = headlineLarge.copy(
            fontFamily = DelaGothicOne,
            fontWeight = FontWeight.Normal,
        ),
        headlineMediumEmphasized = headlineMedium.copy(
            fontFamily = DelaGothicOne,
            fontWeight = FontWeight.Normal,
        ),
        headlineSmallEmphasized = headlineSmall.copy(
            fontFamily = DelaGothicOne,
            fontWeight = FontWeight.Normal,
        ),
        titleLargeEmphasized = titleLarge.copy(
            fontFamily = DelaGothicOne,
            fontWeight = FontWeight.Normal,
        ),
        titleMediumEmphasized = titleMedium.copy(
            fontFamily = DelaGothicOne,
            fontWeight = FontWeight.Normal,
        ),
        titleSmallEmphasized = titleSmall.copy(
            fontFamily = DelaGothicOne,
            fontWeight = FontWeight.Normal,
        ),
        bodyLargeEmphasized = bodyLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyMediumEmphasized = bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        bodySmallEmphasized = bodySmall.copy(fontWeight = FontWeight.SemiBold),
        labelLargeEmphasized = labelLarge,
        labelMediumEmphasized = labelMedium.copy(fontWeight = FontWeight.Bold),
        labelSmallEmphasized = labelSmall,
    )
}

/**
 * Serifu on Material 3 Expressive: Hanko color, shape, and type with the expressive motion
 * scheme. Additive — screens keep using [SerifuTheme] until their migration slice.
 */
@Composable
fun ExpressiveSerifuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialExpressiveTheme(
        colorScheme = if (darkTheme) SerifuExpressiveDarkScheme else SerifuExpressiveLightScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = SerifuExpressiveShapes,
        typography = SerifuExpressiveTypography,
        content = content,
    )
}

/**
 * Hanko-styled loading indicator for screens on [ExpressiveSerifuTheme].
 *
 * This calls the Expressive-only [LoadingIndicator], which has no implementation in stable
 * material3 1.4.0: this file compiles if and only if the 1.6.0-alpha02 alpha is resolved.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SerifuLoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    LoadingIndicator(modifier = modifier, color = color)
}
