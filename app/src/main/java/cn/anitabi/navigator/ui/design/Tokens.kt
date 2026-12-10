package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * v0.3 surface and ink tokens, frozen from docs/design/frontend-v3-prototype.html.
 *
 * Ink matches the marker artwork foreground (rgb 36,36,38 / 243,241,238) so map
 * markers and UI controls read as one system. Work colors come from [WorkColors].
 */
@Immutable
data class AppColors(
    val surface: Color,
    val surfaceMuted: Color,
    val surfaceStrong: Color,
    val ink: Color,
    val inkMuted: Color,
    val inkFaint: Color,
    val hairline: Color,
    val onInk: Color,
    val warning: Color,
    val location: Color,
    val isDark: Boolean,
)

val LightAppColors = AppColors(
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFF2F2F0),
    surfaceStrong = Color(0xFFE6E6E3),
    ink = Color(0xFF242426),
    inkMuted = Color(0xFF5E5E63),
    inkFaint = Color(0xFF8A8A8F),
    hairline = Color(0xFFE2E2DF),
    onInk = Color(0xFFFFFFFF),
    warning = Color(0xFF9A5B00),
    location = Color(0xFF2B6FD6),
    isDark = false,
)

val DarkAppColors = AppColors(
    surface = Color(0xFF1E1E20),
    surfaceMuted = Color(0xFF2A2A2D),
    surfaceStrong = Color(0xFF353538),
    ink = Color(0xFFF3F1EE),
    inkMuted = Color(0xFFB4B4B9),
    inkFaint = Color(0xFF85858B),
    hairline = Color(0xFF38383B),
    onInk = Color(0xFF1E1E20),
    warning = Color(0xFFF0B25A),
    location = Color(0xFF6EA2F2),
    isDark = true,
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }

/** Spacing scale in dp; every layout distance should come from here. */
object Space {
    val xxs = 4.dp
    val xs = 6.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
}

/** Fixed component sizes; touch targets never go below [touch]. */
object Size {
    val touch = 48.dp
    val iconButton = 44.dp
    val icon = 22.dp
    val searchCapsule = 48.dp
    val rowMin = 56.dp
    val thumb = 56.dp
    val chip = 40.dp
    val pill = 44.dp
    val handleWidth = 36.dp
    val handleHeight = 4.dp
    val sideSheetWidth = 380.dp
}

object Shapes {
    val pill = RoundedCornerShape(percent = 50)
    val sheet = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val card = RoundedCornerShape(14.dp)
    val row = RoundedCornerShape(12.dp)
    val thumb = RoundedCornerShape(10.dp)
    val screenshot = RoundedCornerShape(18.dp)
    val badge = RoundedCornerShape(8.dp)
    val dialog = RoundedCornerShape(24.dp)
}

/** Alpha used for the selected-row fill in a work's own color. */
const val SELECTED_ROW_TINT_ALPHA = 0.14f
