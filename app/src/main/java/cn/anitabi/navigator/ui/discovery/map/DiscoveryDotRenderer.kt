package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream

/** White on the light map, near-black on the dark one, so overlapping dots stay countable. */
internal fun discoveryDotStrokeColor(dark: Boolean): Int = if (dark) Color.rgb(30, 30, 32) else Color.WHITE

/**
 * Everything one tile provider needs, fixed at creation: tiles are drawn on SDK worker threads
 * while the map keeps changing, so nothing here may change afterwards.
 */
internal class DiscoveryDotSource(
    val snapshot: DiscoveryDotSnapshot,
    /** On-screen pixels one tile covers at its own zoom, measured from the SDK projection. */
    private val tileScreenPx: Double,
    val bitmapPx: Int,
    private val density: Float,
    private val strokeColor: Int,
) {
    /** PNG bytes for one tile, or `null` when no dot reaches into it. */
    fun tile(x: Int, y: Int, zoom: Int): ByteArray? {
        val style = discoveryDotStyle(zoom.toFloat(), density).scaled((bitmapPx / tileScreenPx).toFloat())
        val dots = discoveryTileDots(snapshot, x, y, zoom, bitmapPx, style.outerRadiusPx)
        if (dots.isEmpty()) return null
        val surface = tileSurface(bitmapPx)
        val canvas = surface.canvas
        val bitmap = surface.bitmap
        val paint = surface.paint
        bitmap.eraseColor(Color.TRANSPARENT)
        dots.forEach { dot ->
            paint.color = strokeColor
            canvas.drawCircle(dot.x, dot.y, style.outerRadiusPx, paint)
            paint.color = dot.color or OPAQUE
            canvas.drawCircle(dot.x, dot.y, style.radiusPx, paint)
        }
        return ByteArrayOutputStream(PNG_BUFFER_BYTES).use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, output)
            output.toByteArray()
        }
    }

    private companion object {
        const val OPAQUE = 0xff000000.toInt()
        const val PNG_QUALITY = 100
        const val PNG_BUFFER_BYTES = 16 * 1024
    }
}

/** One drawing surface per SDK tile thread, shared by every layer so swaps do not pile them up. */
private class TileSurface(val bitmap: Bitmap) {
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
}

private val tileSurfaces = ThreadLocal<TileSurface>()

private fun tileSurface(size: Int): TileSurface {
    val current = tileSurfaces.get()
    if (current != null && current.bitmap.width == size) return current
    current?.bitmap?.recycle()
    return TileSurface(createBitmap(size, size)).also(tileSurfaces::set)
}

/** The bitmap size for a tile shown over [tileScreenPx] pixels: sharp, but never huge. */
internal fun discoveryTileBitmapPx(tileScreenPx: Double): Int =
    tileScreenPx.toInt().coerceIn(MIN_TILE_BITMAP_PX, MAX_TILE_BITMAP_PX)

internal const val MIN_TILE_BITMAP_PX = 256
private const val MAX_TILE_BITMAP_PX = 768
