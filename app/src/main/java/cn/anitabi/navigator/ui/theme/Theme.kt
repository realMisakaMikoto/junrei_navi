package cn.anitabi.navigator.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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

val Paper = Color(0xFFF7F6F2)
val Ink = Color(0xFF20231F)
val Vermilion = Color(0xFFC93E4F)
val Moss = Color(0xFF5F625D)
val Sand = Color(0xFFC9C6BE)
val MutedInk = Color(0xFF5F625D)

val BrandYellow = Color(0xFFF4C95E)
val BrandSky = Color(0xFF9DDBF1)
val SoftVermilion = Color(0xFFF8DADD)
val SurfaceMuted = Color(0xFFECEAE4)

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
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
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
    fontWeight = FontWeight.SemiBold,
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
    CompositionLocalProvider(LocalAppColors provides tokens) {
        MaterialTheme(
            colorScheme = schemeFrom(tokens),
            typography = typography,
            shapes = shapes,
            content = content,
        )
    }
}

@Composable
fun MapSurfaceTheme(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    MaterialTheme(
        colorScheme = colors.copy(
            background = if (dark) Color(0xFF17191C) else Color(0xFFF5F6F7),
            onBackground = if (dark) Color(0xFFE2E3E5) else Color(0xFF202124),
            surface = if (dark) Color(0xFF202226) else Color.White,
            onSurface = if (dark) Color(0xFFE2E3E5) else Color(0xFF202124),
            surfaceContainer = if (dark) Color(0xFF25272B) else Color(0xFFEFF1F3),
            surfaceContainerLow = if (dark) Color(0xFF202226) else Color(0xFFF8F9FA),
            surfaceContainerHigh = if (dark) Color(0xFF303236) else Color(0xFFE9ECEF),
            surfaceContainerHighest = if (dark) Color(0xFF3A3C40) else Color(0xFFE2E5E8),
            onSurfaceVariant = if (dark) Color(0xFFC3C7CC) else Color(0xFF53585F),
            outlineVariant = if (dark) Color(0xFF44474C) else Color(0xFFDDE1E5),
        ),
        content = content,
    )
}
