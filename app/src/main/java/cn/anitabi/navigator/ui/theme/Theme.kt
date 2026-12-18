package cn.anitabi.navigator.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.design.AppColors
import cn.anitabi.navigator.ui.design.DarkAppColors
import cn.anitabi.navigator.ui.design.LightAppColors
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.QuietIndication

// v0.3: Material 3 roles are derived from the neutral tokens in ui/design/Tokens.kt.
// Primary is ink, not a brand hue; work colors carry identity on the map and in rows.
private fun schemeFrom(t: AppColors) = if (t.isDark) {
    darkColorScheme(
        primary = t.ink, onPrimary = t.onInk, primaryContainer = t.surfaceStrong, onPrimaryContainer = t.ink,
        inversePrimary = LightAppColors.ink,
        secondary = t.inkMuted, onSecondary = t.surface, secondaryContainer = t.surfaceMuted, onSecondaryContainer = t.ink,
        tertiary = t.inkMuted, onTertiary = t.surface, tertiaryContainer = t.surfaceMuted, onTertiaryContainer = t.ink,
        background = t.surface, onBackground = t.ink, surface = t.surface, onSurface = t.ink,
        surfaceVariant = t.surfaceMuted, onSurfaceVariant = t.inkMuted, surfaceTint = Color.Transparent,
        inverseSurface = LightAppColors.surface, inverseOnSurface = LightAppColors.ink,
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
        outline = t.inkFaint, outlineVariant = t.hairline, scrim = Color.Black,
        surfaceBright = t.surfaceStrong, surfaceDim = Color(0xFF161618),
        surfaceContainerLowest = Color(0xFF161618), surfaceContainerLow = t.surface, surfaceContainer = t.surfaceMuted,
        surfaceContainerHigh = t.surfaceMuted, surfaceContainerHighest = t.surfaceStrong,
    )
} else {
    lightColorScheme(
        primary = t.ink, onPrimary = t.onInk, primaryContainer = t.surfaceStrong, onPrimaryContainer = t.ink,
        inversePrimary = DarkAppColors.ink,
        secondary = t.inkMuted, onSecondary = t.surface, secondaryContainer = t.surfaceMuted, onSecondaryContainer = t.ink,
        tertiary = t.inkMuted, onTertiary = t.surface, tertiaryContainer = t.surfaceMuted, onTertiaryContainer = t.ink,
        background = t.surface, onBackground = t.ink, surface = t.surface, onSurface = t.ink,
        surfaceVariant = t.surfaceMuted, onSurfaceVariant = t.inkMuted, surfaceTint = Color.Transparent,
        inverseSurface = DarkAppColors.surface, inverseOnSurface = DarkAppColors.ink,
        error = Color(0xFFBA1A1A), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
        outline = t.inkFaint, outlineVariant = t.hairline, scrim = Color.Black,
        surfaceBright = t.surface, surfaceDim = t.surfaceStrong,
        surfaceContainerLowest = t.surface, surfaceContainerLow = t.surface, surfaceContainer = t.surfaceMuted,
        surfaceContainerHigh = t.surfaceMuted, surfaceContainerHighest = t.surfaceStrong,
    )
}

private val typography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    // The quiet label above a group of rows.
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.3.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
)

val NumericTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Medium,
)

/**
 * The one large figure of a card: how far is left, how long the whole trip takes. Light and
 * wide, with digits of equal width so it does not shiver while it counts down.
 */
val DisplayNumeralStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Normal,
    fontSize = 34.sp,
    lineHeight = 40.sp,
    letterSpacing = (-0.5).sp,
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun AnitabiTheme(
    appearance: AppAppearance = AppAppearance.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (appearance) {
        AppAppearance.SYSTEM -> isSystemInDarkTheme()
        AppAppearance.LIGHT -> false
        AppAppearance.DARK -> true
    }
    val tokens = if (dark) DarkAppColors else LightAppColors
    // Everything tappable shows the same faint wash of ink; Material's own controls ripple as faintly.
    val ripple = RippleConfiguration(color = tokens.ink, rippleAlpha = RippleAlpha(0.08f, 0.05f, 0.05f, 0.08f))
    CompositionLocalProvider(LocalAppColors provides tokens, LocalRippleConfiguration provides ripple) {
        MaterialTheme(colorScheme = schemeFrom(tokens), typography = typography, shapes = shapes) {
            // MaterialTheme names its ripple as the indication, so the wash is named inside it.
            CompositionLocalProvider(LocalIndication provides QuietIndication, content = content)
        }
    }
}
