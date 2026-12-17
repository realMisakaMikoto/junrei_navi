package cn.anitabi.navigator.navigation

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.View
import cn.anitabi.navigator.security.AppAppearance

internal data class OverlayPalette(
    val surface: Int,
    val text: Int,
    val supportingText: Int,
    val primary: Int,
    val onPrimary: Int,
    val secondarySurface: Int,
    val outline: Int,
    val error: Int,
    val errorSurface: Int,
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

private val darkOverlayPalette = OverlayPalette(
    surface = Color.rgb(32, 34, 38),
    text = Color.rgb(226, 227, 229),
    supportingText = Color.rgb(195, 199, 204),
    primary = Color.rgb(255, 180, 166),
    onPrimary = Color.rgb(87, 28, 18),
    secondarySurface = Color.rgb(48, 50, 54),
    outline = Color.rgb(68, 71, 76),
    error = Color.rgb(255, 180, 171),
    errorSurface = Color.rgb(78, 35, 32),
)

private val lightOverlayPalette = OverlayPalette(
    surface = Color.WHITE,
    text = Color.rgb(32, 33, 36),
    supportingText = Color.rgb(83, 88, 95),
    primary = Color.rgb(201, 62, 79),
    onPrimary = Color.WHITE,
    secondarySurface = Color.rgb(239, 241, 243),
    outline = Color.rgb(221, 225, 229),
    error = Color.rgb(154, 32, 48),
    errorSurface = Color.rgb(255, 235, 237),
)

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

/** A ball, or one that is cut off flat on the side where it sticks to the edge of the screen. */
internal fun ballOverlayBackground(color: Int, radius: Int, dockedSide: NavigationOverlaySide?): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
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
