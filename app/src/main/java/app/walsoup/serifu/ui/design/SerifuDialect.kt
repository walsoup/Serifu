package app.walsoup.serifu.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.walsoup.serifu.ui.theme.DelaGothicOne
import com.walsoup.linen.LinenColorScheme
import com.walsoup.linen.LinenDialect
import com.walsoup.linen.LinenShapes
import com.walsoup.linen.linenTypography

/**
 * Hanko as a [LinenDialect]. Colors are the existing [LightPalette] and [DarkPalette],
 * not a second copy of the hex values. Screens keep drawing with [Serifu].
 */
val SerifuDialect = LinenDialect(
    lightColors = LightPalette.toLinenScheme(dark = false),
    darkColors = DarkPalette.toLinenScheme(dark = true),
    typography = linenTypography(
        displayFamily = DelaGothicOne,
        bodyFamily = FontFamily.SansSerif,
        monoFamily = FontFamily.Monospace,
    ),
    shapes = LinenShapes(
        small = Serifu.radiusTag,
        medium = Serifu.radiusControl,
        large = Serifu.radiusSurface,
        // Serifu pills use RoundedCornerShape(100), a 100% corner. 100dp is a stadium on every Linen control.
        pill = 100.dp,
    ),
)

private fun Palette.toLinenScheme(dark: Boolean) = LinenColorScheme(
    ground = bg,
    surface = surface,
    surfaceMuted = surfaceAlt,
    hairline = hairline,
    ink = text,
    inkMuted = textSecondary,
    inkSubtle = muted,
    accent = primary,
    onAccent = onPrimary,
    accentMuted = primaryText,
    accentContainer = container,
    danger = primary,
    onDanger = onPrimary,
    positive = positive,
    onPositive = if (dark) bg else onPrimary,
    // Hanko has no scrim token. The wash is espresso, the same hex as light ink and dark ground.
    scrim = Color(0xFF16140F).copy(alpha = if (dark) 0.72f else 0.38f),
    isDark = dark,
)
