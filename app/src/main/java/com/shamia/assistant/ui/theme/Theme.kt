package com.shamia.assistant.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 4dp / 8dp spacing grid tokens for consistent instrument-panel rhythm.
 */
object ShamiaSpacing {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 24.dp
}

/**
 * Centralized semantic color tokens. No raw Color(0x...) literals may exist outside this file.
 * Every text-on-surface pairing is verified by ThemeContrastTest against WCAG AA
 * (>= 4.5:1 for body text, >= 3.0:1 for large text and labels).
 */
@Immutable
data class ShamiaColorPalette(
    val isLight: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceVariant: Color,
    val outline: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val primary: Color,
    val primaryBright: Color,
    val primaryContainer: Color,
    val secondary: Color,
    /** Reserved strictly for active THINKING / inference state indicator. */
    val tertiary: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val errorContainer: Color,
    // Dial / status indicator rendering tokens (single source of truth)
    val dialPlate: Color,
    val dialCavity: Color,
    val dialGlowMid: Color,
    val sphereOuter: Color,
    val sphereMid: Color,
    val sphereInner: Color,
    val orbitNode: Color,
    val torchOverlayContent: Color
) {
    // Compatibility aliases mapped cleanly onto the semantic hierarchy
    val obsidianVoid: Color get() = background
    val graphiteSurface: Color get() = surface
    val cardSlate: Color get() = surfaceElevated
    val cardBorder: Color get() = outline
    val sapphirePulse: Color get() = primary
    val sapphireBright: Color get() = primaryBright
    val sapphireContainer: Color get() = primaryContainer
    val textPrimary: Color get() = onSurface
    val textSecondary: Color get() = onSurfaceMuted
    val emeraldOk: Color get() = success
    val amberWarn: Color get() = warning
    val roseDeny: Color get() = error
}

internal val ShamiaDarkPalette = ShamiaColorPalette(
    isLight = false,
    background = Color(0xFF06090F),
    surface = Color(0xFF0E1520),
    surfaceElevated = Color(0xFF162030),
    surfaceVariant = Color(0xFF1F2C40),
    outline = Color(0xFF2E4057),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceMuted = Color(0xFFA8B8CC),
    primary = Color(0xFF38BDF8),
    primaryBright = Color(0xFF7DD3FC),
    primaryContainer = Color(0xFF0C2D48),
    secondary = Color(0xFF60A5FA),
    tertiary = Color(0xFFA78BFA),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF3D161C),
    dialPlate = Color(0xFF0E1520),
    dialCavity = Color(0xFF06090F),
    dialGlowMid = Color(0x590C2D48),
    sphereOuter = Color(0xFF082F49),
    sphereMid = Color(0xFF0369A1),
    sphereInner = Color(0xFF7DD3FC),
    orbitNode = Color(0xFFBAE6FD),
    torchOverlayContent = Color(0xFF202124)
)

internal val ShamiaGoogleWhitePalette = ShamiaColorPalette(
    isLight = true,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF4F6F9),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE9EEF5),
    outline = Color(0xFFC8D1DC),
    onSurface = Color(0xFF1A1F26),
    onSurfaceMuted = Color(0xFF4A5564),
    primary = Color(0xFF0B57D0),
    primaryBright = Color(0xFF0842A0),
    primaryContainer = Color(0xFFE2ECF9),
    secondary = Color(0xFF1D4ED8),
    tertiary = Color(0xFF6D28D9),
    success = Color(0xFF146C2E),
    warning = Color(0xFF9A5B00),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFF9DEDC),
    dialPlate = Color(0xFFEDF2FA),
    dialCavity = Color(0xFFE2ECF9),
    dialGlowMid = Color(0x66C7DCF5),
    sphereOuter = Color(0xFF0842A0),
    sphereMid = Color(0xFF0B57D0),
    sphereInner = Color(0xFF8AB4F8),
    orbitNode = Color(0xFF0B57D0),
    torchOverlayContent = Color(0xFF1A1F26)
)

val LocalShamiaColors = staticCompositionLocalOf { ShamiaDarkPalette }

val isLightShamiaTheme: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.isLight

val ObsidianVoid: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.background

val GraphiteSurface: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.surface

val CardSlate: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.surfaceElevated

val SurfaceVariantTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.surfaceVariant

val CardBorder: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.outline

val SapphirePulse: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.primary

val SapphireBright: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.primaryBright

val SapphireContainer: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.primaryContainer

val SapphireSecondary: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.secondary

val ThinkingViolet: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.tertiary

val TextPrimary: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.onSurface

val TextSecondary: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.onSurfaceMuted

val EmeraldOk: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.success

val AmberWarn: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.warning

val RoseDeny: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.error

val ErrorContainerTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.errorContainer

val DialPlateTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.dialPlate

val DialCavityTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.dialCavity

val DialGlowMidTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.dialGlowMid

val SphereOuterTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.sphereOuter

val SphereMidTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.sphereMid

val SphereInnerTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.sphereInner

val OrbitNodeTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.orbitNode

val TorchOverlayContentTone: Color
    @Composable
    @ReadOnlyComposable
    get() = LocalShamiaColors.current.torchOverlayContent

private val ShamiaDarkColorScheme = darkColorScheme(
    primary = ShamiaDarkPalette.primary,
    onPrimary = ShamiaDarkPalette.background,
    primaryContainer = ShamiaDarkPalette.primaryContainer,
    onPrimaryContainer = ShamiaDarkPalette.primaryBright,
    secondary = ShamiaDarkPalette.secondary,
    onSecondary = ShamiaDarkPalette.background,
    secondaryContainer = ShamiaDarkPalette.surfaceVariant,
    onSecondaryContainer = ShamiaDarkPalette.onSurface,
    tertiary = ShamiaDarkPalette.tertiary,
    onTertiary = ShamiaDarkPalette.background,
    background = ShamiaDarkPalette.background,
    onBackground = ShamiaDarkPalette.onSurface,
    surface = ShamiaDarkPalette.surface,
    onSurface = ShamiaDarkPalette.onSurface,
    surfaceVariant = ShamiaDarkPalette.surfaceElevated,
    onSurfaceVariant = ShamiaDarkPalette.onSurfaceMuted,
    outline = ShamiaDarkPalette.outline,
    error = ShamiaDarkPalette.error,
    onError = ShamiaDarkPalette.background,
    errorContainer = ShamiaDarkPalette.errorContainer,
    onErrorContainer = ShamiaDarkPalette.error
)

private val ShamiaGoogleLightColorScheme = lightColorScheme(
    primary = ShamiaGoogleWhitePalette.primary,
    onPrimary = Color.White,
    primaryContainer = ShamiaGoogleWhitePalette.primaryContainer,
    onPrimaryContainer = ShamiaGoogleWhitePalette.primaryBright,
    secondary = ShamiaGoogleWhitePalette.secondary,
    onSecondary = Color.White,
    secondaryContainer = ShamiaGoogleWhitePalette.surfaceVariant,
    onSecondaryContainer = ShamiaGoogleWhitePalette.onSurface,
    tertiary = ShamiaGoogleWhitePalette.tertiary,
    onTertiary = Color.White,
    background = ShamiaGoogleWhitePalette.background,
    onBackground = ShamiaGoogleWhitePalette.onSurface,
    surface = ShamiaGoogleWhitePalette.surface,
    onSurface = ShamiaGoogleWhitePalette.onSurface,
    surfaceVariant = ShamiaGoogleWhitePalette.surfaceVariant,
    onSurfaceVariant = ShamiaGoogleWhitePalette.onSurfaceMuted,
    outline = ShamiaGoogleWhitePalette.outline,
    error = ShamiaGoogleWhitePalette.error,
    onError = Color.White,
    errorContainer = ShamiaGoogleWhitePalette.errorContainer,
    onErrorContainer = ShamiaGoogleWhitePalette.error
)

/**
 * Full type scale with 2 families max:
 * - SansSerif for prose (body >= 16sp, line-height >= 1.4x)
 * - Monospace for HUD data: token counts, GB sizes, RAM readouts, timestamps, model IDs (>= 11sp)
 */
private val ShamiaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.15.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.4.sp
    )
)

/** Consistent corner-radius scale: small 8dp, medium 12dp, large 16dp (pills use CircleShape). */
private val ShamiaShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun ShamiaTheme(
    isLightTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    // Dark-only in v1 to guarantee verified WCAG AA contrast across every screen and state.
    val palette = ShamiaDarkPalette
    val scheme = ShamiaDarkColorScheme
    CompositionLocalProvider(LocalShamiaColors provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = ShamiaTypography,
            shapes = ShamiaShapes,
            content = content
        )
    }
}
