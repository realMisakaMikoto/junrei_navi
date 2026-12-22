package cn.anitabi.navigator.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.util.StateSet
import android.view.View
import androidx.compose.ui.graphics.toArgb
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.design.AppColors
import cn.anitabi.navigator.ui.design.DarkAppColors
import cn.anitabi.navigator.ui.design.LightAppColors
import kotlin.math.roundToInt

/** The pill drawn inside a button of 48 dp. */
private const val PILL_HEIGHT_DP = 40
private const val PILL_SIDE_INSET_DP = 2
private const val PILL_END_INSET_DP = 4
private const val PRESSED_ALPHA = 0.32f

/** The paper and ink of the app's own cards, for the views of the floating window. */
internal data class OverlayPalette(
    val surface: Int,
    val text: Int,
    val supportingText: Int,
    val primary: Int,
    val onPrimary: Int,
    val secondarySurface: Int,
    val pressed: Int,
    val outline: Int,
)

/** The floating window sits on other apps, so it follows this app's own light or dark choice. */
internal fun overlayPalette(context: Context, appearance: AppAppearance): OverlayPalette {
    val dark = when (appearance) {
        AppAppearance.SYSTEM -> context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        AppAppearance.LIGHT -> false
        AppAppearance.DARK -> true
    }
    return if (dark) darkOverlayPalette else lightOverlayPalette
}

private val lightOverlayPalette = LightAppColors.toOverlayPalette()
private val darkOverlayPalette = DarkAppColors.toOverlayPalette()

private fun AppColors.toOverlayPalette() = OverlayPalette(
    surface = surface.toArgb(),
    text = ink.toArgb(),
    supportingText = inkMuted.toArgb(),
    primary = ink.toArgb(),
    onPrimary = onInk.toArgb(),
    secondarySurface = surfaceMuted.toArgb(),
    pressed = inkFaint.copy(alpha = PRESSED_ALPHA).toArgb(),
    outline = hairline.toArgb(),
)

/** One color while the view can be pressed and another while it cannot. */
internal fun overlayStateColors(enabled: Int, disabled: Int): ColorStateList =
    ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), StateSet.WILD_CARD), intArrayOf(disabled, enabled))

/** A pill that is a little smaller than the area to touch, like the chips in the app. */
internal fun pillOverlayBackground(colors: ColorStateList, pressed: Int, density: Float): Drawable {
    val pill = GradientDrawable().apply {
        color = colors
        cornerRadius = PILL_HEIGHT_DP / 2f * density
    }
    val sides = (PILL_SIDE_INSET_DP * density).roundToInt()
    val ends = (PILL_END_INSET_DP * density).roundToInt()
    return InsetDrawable(RippleDrawable(ColorStateList.valueOf(pressed), pill, null), sides, ends, sides, ends)
}

internal fun roundedOverlayBackground(
    color: Int,
    radius: Int,
    strokeWidth: Int = 0,
    strokeColor: Int = Color.TRANSPARENT,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    setColor(color)
    cornerRadius = radius.toFloat()
    if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
}

/**
 * A ball, or one that is cut off flat on the side where it sticks to the edge of the screen. Like the
 * map markers it has a ring, so that it stands out on a dark map as well.
 */
internal fun ballOverlayBackground(
    color: Int,
    radius: Int,
    dockedSide: NavigationOverlaySide?,
    ringWidth: Int,
    ringColor: Int,
): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        setStroke(ringWidth, ringColor)
        val left = if (dockedSide == NavigationOverlaySide.LEFT) 0f else radius.toFloat()
        val right = if (dockedSide == NavigationOverlaySide.RIGHT) 0f else radius.toFloat()
        // Two numbers for each corner, clockwise from the top left.
        cornerRadii = floatArrayOf(left, left, right, right, right, right, left, left)
    }

/** Two columns of dots: drag here to move the window. */
internal class OverlayDragGripView(context: Context, foregroundColor: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = foregroundColor }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val radius = 1.5f * density
        listOf(-4f, 4f).forEach { xOffset ->
            listOf(-7f, 0f, 7f).forEach { yOffset ->
                canvas.drawCircle(width / 2f + xOffset * density, height / 2f + yOffset * density, radius, paint)
            }
        }
    }
}

/** Three corner strokes: drag here to change the window's size. */
internal class OverlayResizeHandleView(context: Context, foregroundColor: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = foregroundColor
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        paint.strokeWidth = 1.8f * density
        val right = width - 10f * density
        val bottom = height - 10f * density
        listOf(0f, 6f, 12f).forEach { inset -> canvas.drawLine(right - inset, bottom, right, bottom - inset, paint) }
    }
}
