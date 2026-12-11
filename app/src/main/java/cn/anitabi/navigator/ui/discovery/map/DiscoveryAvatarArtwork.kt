package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val AVATAR_RADIUS_DP = 20f
private const val AVATAR_RING_DP = 2.5f
/** Clear space around the ring so its anti-aliased edge is never cut off by the bitmap edge. */
private const val AVATAR_EDGE_DP = 1f
private const val AVATAR_LABEL_GAP_DP = 2f
private const val AVATAR_LABEL_MAX_DP = 120f
private const val AVATAR_LABEL_HALO_DP = 3f
private const val AVATAR_LABEL_SP = 14

private fun ink(dark: Boolean) = if (dark) Color.rgb(243, 241, 238) else Color.rgb(36, 36, 38)
private fun surface(dark: Boolean) = if (dark) Color.rgb(40, 40, 42) else Color.WHITE

/** The cover disc's centre is the anchor; the name hangs below it. */
internal data class DiscoveryAvatarLayout(
    val width: Int,
    val height: Int,
    val centerY: Float,
    val radius: Float,
    val ring: Float,
    val label: String,
    val labelPaint: TextPaint,
) {
    /** Extent around the anchor, for collision checks. */
    val bounds: ScreenRect get() = ScreenRect(-width / 2f, -centerY, width / 2f, height - centerY)
}

internal fun discoveryAvatarLayout(title: String, fontDensity: Density, dark: Boolean): DiscoveryAvatarLayout {
    val scale = fontDensity.density
    val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = with(fontDensity) { AVATAR_LABEL_SP.sp.toPx() }
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        color = ink(dark)
    }
    val label = TextUtils.ellipsize(title, labelPaint, AVATAR_LABEL_MAX_DP * scale, TextUtils.TruncateAt.END).toString()
    val radius = AVATAR_RADIUS_DP * scale
    val ring = AVATAR_RING_DP * scale
    val halo = AVATAR_LABEL_HALO_DP * scale
    val metrics = labelPaint.fontMetrics
    val edge = AVATAR_EDGE_DP * scale
    val disc = 2 * (radius + ring + edge)
    val width = ceil(maxOf(disc, labelPaint.measureText(label) + 2 * halo)).toInt()
    val height = ceil(disc + AVATAR_LABEL_GAP_DP * scale + (metrics.bottom - metrics.top) + halo).toInt()
    return DiscoveryAvatarLayout(width, height, radius + ring + edge, radius, ring, label, labelPaint)
}

/** A work's round cover (or its colour and first character) with a ring, and its name below. */
internal fun discoveryAvatarArtwork(
    title: String,
    colorArgb: Int,
    cover: Bitmap?,
    fontDensity: Density,
    dark: Boolean,
): DiscoveryMarkerBitmap {
    val layout = discoveryAvatarLayout(title, fontDensity, dark)
    val bitmap = createBitmap(layout.width, layout.height)
    val canvas = Canvas(bitmap)
    val centerX = layout.width / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = if (dark) Color.rgb(243, 241, 238) else Color.WHITE
    canvas.drawCircle(centerX, layout.centerY, layout.radius + layout.ring, paint)
    if (cover != null) drawCover(canvas, cover, centerX, layout.centerY, layout.radius, paint)
    else drawInitial(canvas, title, colorArgb or OPAQUE, centerX, layout.centerY, layout.radius, fontDensity)
    drawLabel(canvas, layout, centerX, fontDensity.density, dark)
    return DiscoveryMarkerBitmap(bitmap, .5f, layout.centerY / layout.height)
}

private fun drawCover(canvas: Canvas, cover: Bitmap, centerX: Float, centerY: Float, radius: Float, paint: Paint) {
    val target = RectF(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
    // Centre-crop the cover into the disc.
    val side = minOf(cover.width, cover.height)
    val left = (cover.width - side) / 2
    val top = (cover.height - side) / 3
    paint.isFilterBitmap = true
    canvas.withClip(Path().apply { addCircle(centerX, centerY, radius, Path.Direction.CW) }) {
        drawBitmap(cover, Rect(left, top, left + side, top + side), target, paint)
    }
}

private fun drawInitial(canvas: Canvas, title: String, color: Int, centerX: Float, centerY: Float, radius: Float, fontDensity: Density) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    canvas.drawCircle(centerX, centerY, radius, paint)
    val initial = title.trim().let { if (it.isEmpty()) "" else it.substring(0, it.offsetByCodePoints(0, 1)) }
    if (initial.isEmpty()) return
    paint.color = Color.WHITE
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = Typeface.DEFAULT_BOLD
    paint.textSize = with(fontDensity) { 18.sp.toPx() }.coerceAtMost(radius * 1.2f)
    val metrics = paint.fontMetrics
    canvas.drawText(initial, centerX, centerY - (metrics.top + metrics.bottom) / 2, paint)
}

private fun drawLabel(canvas: Canvas, layout: DiscoveryAvatarLayout, centerX: Float, density: Float, dark: Boolean) {
    if (layout.label.isEmpty()) return
    val paint = layout.labelPaint
    val baseline = layout.centerY + layout.radius + layout.ring + AVATAR_LABEL_GAP_DP * density - paint.fontMetrics.top
    val fill = paint.color
    // A halo in the map's surface colour keeps the name readable over roads and labels.
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = AVATAR_LABEL_HALO_DP * density
    paint.strokeJoin = Paint.Join.ROUND
    paint.color = surface(dark)
    canvas.drawText(layout.label, centerX, baseline, paint)
    paint.style = Paint.Style.FILL
    paint.color = fill
    canvas.drawText(layout.label, centerX, baseline, paint)
}

private const val HIGHLIGHT_FOCUSED_RADIUS_DP = 8f
private const val HIGHLIGHT_SELECTED_RADIUS_DP = 11f
private const val HIGHLIGHT_RING_DP = 3f

/** The open place, or a place picked for a route: a larger dot above the tiles, centred on it. */
internal fun discoveryHighlightArtwork(colorArgb: Int, selected: Boolean, density: Float, dark: Boolean): DiscoveryMarkerBitmap {
    val radius = (if (selected) HIGHLIGHT_SELECTED_RADIUS_DP else HIGHLIGHT_FOCUSED_RADIUS_DP) * density
    val ring = HIGHLIGHT_RING_DP * density
    val size = ceil(2 * (radius + ring + density)).toInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = if (selected) ink(dark) else surface(dark)
    canvas.drawCircle(center, center, radius + ring, paint)
    paint.color = colorArgb or OPAQUE
    canvas.drawCircle(center, center, radius, paint)
    if (selected) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f * density
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawPath(Path().apply {
            moveTo(center - 5f * density, center)
            lineTo(center - 1f * density, center + 4f * density)
            lineTo(center + 6f * density, center - 4f * density)
        }, paint)
    }
    return DiscoveryMarkerBitmap(bitmap, .5f, .5f)
}

private const val OPAQUE = 0xff000000.toInt()

/** Bitmap pixels a cover needs: the disc at this density, never the full screenshot. */
internal fun discoveryAvatarCoverPx(density: Float): Int = (2 * AVATAR_RADIUS_DP * density).roundToInt()
