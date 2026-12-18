package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap
import kotlin.math.ceil

/**
 * [approximate] is a position that only says roughly where the user is. It is drawn as a ring
 * instead of a dot and never gets an arrow, since such a position has no direction worth showing.
 */
internal data class DiscoveryUserLocationStyle(
    val density: Float,
    val dark: Boolean,
    val headingAvailable: Boolean,
    val approximate: Boolean = false,
)

/** The middle taken out of an approximate position's dot, which leaves a ring of the same size. */
private const val APPROXIMATE_HOLE_RADIUS_DP = 3.5f

/** The blue of the user's dot, which its accuracy disc shares. */
internal fun discoveryUserLocationColor(dark: Boolean): Int =
    if (dark) Color.rgb(138, 180, 248) else Color.rgb(23, 105, 224)

/** North points up; rotation belongs to the SDK marker, never to a newly rasterized bitmap. */
internal fun discoveryUserLocationArtwork(style: DiscoveryUserLocationStyle): DiscoveryMarkerBitmap {
    val scale = style.density
    val size = ceil(40f * scale).toInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val blue = discoveryUserLocationColor(style.dark)
    val outline = if (style.dark) Color.rgb(32, 34, 38) else Color.WHITE
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    if (style.headingAvailable && !style.approximate) {
        val arrow = Path().apply {
            moveTo(center, center - 17f * scale)
            lineTo(center - 10f * scale, center - 5f * scale)
            lineTo(center + 10f * scale, center - 5f * scale)
            close()
        }
        paint.color = outline
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * scale
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(arrow, paint)
        paint.style = Paint.Style.FILL
        paint.color = blue
        canvas.drawPath(arrow, paint)
    }
    paint.color = outline
    canvas.drawCircle(center, center, 9f * scale, paint)
    paint.color = blue
    canvas.drawCircle(center, center, 6f * scale, paint)
    if (style.approximate) {
        paint.color = outline
        canvas.drawCircle(center, center, APPROXIMATE_HOLE_RADIUS_DP * scale, paint)
    }
    return DiscoveryMarkerBitmap(bitmap, .5f, .5f)
}
