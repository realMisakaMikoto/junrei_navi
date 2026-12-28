package cn.anitabi.navigator.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import kotlin.math.max
import kotlin.math.roundToInt

/** Where the floating window may sit on this screen, and how big it is in pixels. */
internal class NavigationOverlayScreen(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    private var legacyInsets: Rect? = null

    fun dp(value: Int): Int = (value * density).roundToInt()

    fun toDp(pixels: Int): Int = (pixels / density).roundToInt()

    val density: Float get() = context.resources.displayMetrics.density

    val sizing: NavigationOverlaySizing
        get() = NavigationOverlaySizing(
            defaultPanelWidth = dp(DEFAULT_PANEL_WIDTH_DP),
            defaultPanelHeight = dp(DEFAULT_PANEL_HEIGHT_DP),
            minimumPanelWidth = dp(MINIMUM_PANEL_WIDTH_DP),
            minimumPanelHeight = dp(MINIMUM_PANEL_HEIGHT_DP),
            bubbleSize = dp(BUBBLE_SIZE_DP),
            dockedBubbleWidth = dp(DOCKED_BUBBLE_WIDTH_DP),
            initialTopOffset = dp(INITIAL_TOP_OFFSET_DP),
        ).forFontScale(context.resources.configuration.fontScale)

    /** The screen without system bars and cutouts, and with a small margin. */
    val viewport: NavigationOverlayViewport
        get() {
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) currentBounds() else legacyBounds()
            val margin = dp(MARGIN_DP)
            val inner = Rect(raw.left + margin, raw.top + margin, raw.right - margin, raw.bottom - margin)
            return if (inner.right > inner.left && inner.bottom > inner.top) {
                NavigationOverlayViewport(inner.left, inner.top, inner.right, inner.bottom, sideMargin = margin)
            } else {
                NavigationOverlayViewport(
                    raw.left, raw.top, raw.right.coerceAtLeast(raw.left + 1), raw.bottom.coerceAtLeast(raw.top + 1),
                )
            }
        }

    /** Android 10 and older only tell a window its insets, so the last ones are kept. */
    fun noteInsets(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) legacyInsets = safeInsets(insets)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun currentBounds(): Rect {
        val metrics = windowManager.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val bounds = metrics.bounds
        return Rect(
            bounds.left + insets.left, bounds.top + insets.top, bounds.right - insets.right, bounds.bottom - insets.bottom,
        )
    }

    @Suppress("DEPRECATION")
    private fun legacyBounds(): Rect {
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        legacyInsets?.let { insets ->
            val left = insets.left.coerceIn(0, metrics.widthPixels - 1)
            val top = insets.top.coerceIn(0, metrics.heightPixels - 1)
            return Rect(
                left,
                top,
                (metrics.widthPixels - insets.right).coerceAtLeast(left + 1),
                (metrics.heightPixels - insets.bottom).coerceAtLeast(top + 1),
            )
        }
        val top = systemDimension("status_bar_height")
        val barWidth = systemDimension("navigation_bar_width")
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return if (landscape && barWidth > 0) {
            Rect(0, top, (metrics.widthPixels - barWidth).coerceAtLeast(1), metrics.heightPixels)
        } else {
            val bottom = metrics.heightPixels - systemDimension("navigation_bar_height")
            Rect(0, top, metrics.widthPixels, bottom.coerceAtLeast(top + 1))
        }
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun systemDimension(name: String): Int {
        val identifier = context.resources.getIdentifier(name, "dimen", "android")
        return if (identifier == 0) 0 else context.resources.getDimensionPixelSize(identifier)
    }

    @Suppress("DEPRECATION")
    private fun safeInsets(insets: WindowInsets): Rect {
        val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cutoutInsets(insets) else Rect()
        return Rect(
            max(max(insets.systemWindowInsetLeft, insets.stableInsetLeft), cutout.left),
            max(max(insets.systemWindowInsetTop, insets.stableInsetTop), cutout.top),
            max(max(insets.systemWindowInsetRight, insets.stableInsetRight), cutout.right),
            max(max(insets.systemWindowInsetBottom, insets.stableInsetBottom), cutout.bottom),
        )
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun cutoutInsets(insets: WindowInsets): Rect = insets.displayCutout
        ?.let { Rect(it.safeInsetLeft, it.safeInsetTop, it.safeInsetRight, it.safeInsetBottom) }
        ?: Rect()

    companion object {
        const val DEFAULT_PANEL_WIDTH_DP = 232
        const val DEFAULT_PANEL_HEIGHT_DP = 220
        private const val MINIMUM_PANEL_WIDTH_DP = 216
        private const val MINIMUM_PANEL_HEIGHT_DP = 196
        const val BUBBLE_SIZE_DP = 48
        private const val DOCKED_BUBBLE_WIDTH_DP = 40
        private const val INITIAL_TOP_OFFSET_DP = 72
        private const val MARGIN_DP = 8
    }
}

/** Remembers where the user put the floating window, as parts of the screen rather than pixels. */
internal class NavigationOverlayStore(context: Context, private val screen: NavigationOverlayScreen, guided: Boolean = false) {
    private val preferences = context.getSharedPreferences(if (guided) "guide_overlay" else PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun restore(): NavigationOverlayLayout {
        val defaults = defaultNavigationOverlayLayout(screen.viewport, screen.sizing)
        if (!preferences.contains(KEY_PANEL_WIDTH_DP)) return defaults
        val collapsed = read(false) { getBoolean(KEY_COLLAPSED, it) }
        return restoreNavigationOverlayLayout(
            form = if (collapsed) NavigationOverlayForm.BUBBLE else NavigationOverlayForm.PANEL,
            position = NavigationOverlayPosition(
                horizontalFraction = read(defaults.position.horizontalFraction) { getFloat(KEY_HORIZONTAL_FRACTION, it) },
                verticalFraction = read(defaults.position.verticalFraction) { getFloat(KEY_VERTICAL_FRACTION, it) },
            ),
            panelWidth = screen.dp(read(NavigationOverlayScreen.DEFAULT_PANEL_WIDTH_DP) { getInt(KEY_PANEL_WIDTH_DP, it) }),
            panelHeight = screen.dp(read(NavigationOverlayScreen.DEFAULT_PANEL_HEIGHT_DP) { getInt(KEY_PANEL_HEIGHT_DP, it) }),
            sizing = screen.sizing,
        )
    }

    fun save(layout: NavigationOverlayLayout) = preferences.edit {
        putBoolean(KEY_COLLAPSED, layout.form == NavigationOverlayForm.BUBBLE)
        putFloat(KEY_HORIZONTAL_FRACTION, layout.position.horizontalFraction)
        putFloat(KEY_VERTICAL_FRACTION, layout.position.verticalFraction)
        putInt(KEY_PANEL_WIDTH_DP, screen.toDp(layout.panelWidth))
        putInt(KEY_PANEL_HEIGHT_DP, screen.toDp(layout.panelHeight))
    }

    /** A value of another type, left by some other build, counts as not set. */
    private fun <T> read(default: T, get: SharedPreferences.(T) -> T): T = try {
        preferences.get(default)
    } catch (_: ClassCastException) {
        default
    }

    companion object {
        /** The name and keys of v0.3.1, so an upgrade keeps the window where it was. */
        const val PREFERENCES_NAME = "transit_overlay_layout"
        private const val KEY_COLLAPSED = "collapsed"
        private const val KEY_HORIZONTAL_FRACTION = "horizontal_fraction"
        private const val KEY_VERTICAL_FRACTION = "vertical_fraction"
        private const val KEY_PANEL_WIDTH_DP = "panel_width_dp"
        private const val KEY_PANEL_HEIGHT_DP = "panel_height_dp"
    }
}
