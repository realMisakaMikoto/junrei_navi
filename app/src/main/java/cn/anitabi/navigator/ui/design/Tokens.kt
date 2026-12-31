package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Surface and ink tokens: paper and ink, nothing else. The palette is the v0.3 one, frozen from
 * docs/design/frontend-v3-prototype.html.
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
    /** For signs, and for controls that cannot be used. Words that tell something are never this faint. */
    val inkFaint: Color,
    val hairline: Color,
    /** Edges which identify an interactive control, including on muted paper. */
    val actionOutline: Color,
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
    actionOutline = Color(0xFF77777E),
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
    actionOutline = Color(0xFF98989F),
    onInk = Color(0xFF1E1E20),
    warning = Color(0xFFF0B25A),
    location = Color(0xFF6EA2F2),
    isDark = true,
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }

/** What a filled control is painted with, and the words on it. */
@Immutable
internal data class FillAndInk(val fill: Color, val ink: Color)

/**
 * The ink capsule of a card or a dialog. One that cannot be pressed often says what is going on,
 * as "正在生成路线" does, so its words stay as easy to read as others.
 */
internal fun AppColors.capsule(enabled: Boolean): FillAndInk =
    if (enabled) FillAndInk(ink, onInk) else FillAndInk(surfaceStrong, inkMuted)

/** A chip that is chosen or not. What is chosen can be read even while it cannot be changed. */
internal fun AppColors.chip(selected: Boolean, enabled: Boolean): FillAndInk =
    if (selected) FillAndInk(if (enabled) ink else inkMuted, onInk) else FillAndInk(surfaceMuted, if (enabled) ink else inkFaint)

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

/**
 * Component sizes. What holds words takes its height as the least one and grows with the text;
 * what can be tapped is never smaller than [touch], even where less of it is drawn.
 */
object Size {
    val touch = 48.dp
    val icon = 24.dp
    val searchCapsule = 48.dp
    val rowMin = 56.dp
    val thumb = 64.dp
    val button = 52.dp
    val chip = 40.dp
    val pill = 44.dp
    val handleWidth = 32.dp
    val handleHeight = 4.dp
    val sideSheetWidth = 380.dp
}

object Shapes {
    /**
     * A capsule up to the height of a button. What large text makes taller becomes a rounded block,
     * as rounder corners would cut into its first and last line.
     */
    val pill = RoundedCornerShape(Size.button / 2)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val card = RoundedCornerShape(20.dp)
    val row = RoundedCornerShape(16.dp)
    val thumb = RoundedCornerShape(14.dp)
    val screenshot = RoundedCornerShape(20.dp)
    val badge = RoundedCornerShape(8.dp)
    val dialog = RoundedCornerShape(28.dp)
}
