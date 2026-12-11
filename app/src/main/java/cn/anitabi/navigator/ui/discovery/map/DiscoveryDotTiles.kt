package cn.anitabi.navigator.ui.discovery.map

import kotlin.math.floor
import kotlin.math.pow

/** Dot size on screen: a small speck for a country, a comfortable spot on a street. */
internal data class DiscoveryDotStyle(val radiusPx: Float, val strokePx: Float) {
    val outerRadiusPx: Float get() = radiusPx + strokePx

    fun scaled(factor: Float) = DiscoveryDotStyle(radiusPx * factor, strokePx * factor)
}

private const val DOT_SMALL_ZOOM = 4f
private const val DOT_LARGE_ZOOM = 14f
private const val DOT_SMALL_RADIUS_DP = 2.5f
private const val DOT_LARGE_RADIUS_DP = 5f
private const val DOT_SMALL_STROKE_DP = 1f
private const val DOT_LARGE_STROKE_DP = 1.5f

internal fun discoveryDotStyle(zoom: Float, density: Float): DiscoveryDotStyle {
    val t = ((zoom - DOT_SMALL_ZOOM) / (DOT_LARGE_ZOOM - DOT_SMALL_ZOOM)).coerceIn(0f, 1f)
    val radius = DOT_SMALL_RADIUS_DP + (DOT_LARGE_RADIUS_DP - DOT_SMALL_RADIUS_DP) * t
    val stroke = DOT_SMALL_STROKE_DP + (DOT_LARGE_STROKE_DP - DOT_SMALL_STROKE_DP) * t
    return DiscoveryDotStyle(radius * density, stroke * density)
}

/** A dot to draw in one tile, in that tile's bitmap pixels. */
internal data class DiscoveryTileDot(val x: Float, val y: Float, val color: Int)

/**
 * The dots whose discs reach into tile ([tileX], [tileY]) at [zoom], bottom first. Dots on a
 * tile edge appear in every tile they touch. Within one global cell of half a radius only the
 * top dot is kept, which bounds the work in dense tiles; the grid is global so neighbouring
 * tiles agree on which dot stays.
 */
internal fun discoveryTileDots(
    snapshot: DiscoveryDotSnapshot,
    tileX: Int,
    tileY: Int,
    zoom: Int,
    bitmapPx: Int,
    outerRadiusPx: Float,
    checkActive: () -> Unit = {},
): List<DiscoveryTileDot> {
    if (zoom !in 0..MAX_TILE_ZOOM) return emptyList()
    val count = 1 shl zoom
    if (tileY !in 0 until count) return emptyList()
    if (tileX !in 0 until count) return discoveryTileDots(snapshot, Math.floorMod(tileX, count), tileY, zoom, bitmapPx, outerRadiusPx, checkActive)
    val tiles = 2.0.pow(zoom)
    val worldPx = tiles * bitmapPx
    val pad = outerRadiusPx / worldPx
    val fromX = tileX / tiles - pad
    val toX = (tileX + 1) / tiles + pad
    val fromY = tileY / tiles - pad
    val toY = (tileY + 1) / tiles + pad
    val found = ArrayList<Int>()
    val shifts = ArrayList<Double>()
    fun collect(from: Double, to: Double, shift: Double) {
        val before = found.size
        snapshot.query(from, to, fromY, toY, found)
        repeat(found.size - before) { shifts += shift }
    }
    collect(maxOf(fromX, 0.0), minOf(toX, 1.0), 0.0)
    // Dots just across the antimeridian still reach into the edge tiles.
    if (fromX < 0.0) collect(fromX + 1.0, 1.0, -1.0)
    if (toX > 1.0) collect(0.0, toX - 1.0, 1.0)
    checkActive()
    val cell = maxOf(1.0, outerRadiusPx / 2.0)
    val topInCell = HashMap<Long, Int>(found.size)
    found.forEachIndexed { position, index ->
        val world = snapshot.worldAt(index)
        val globalX = (world.x + shifts[position]) * worldPx
        val key = cellKey(floor(globalX / cell).toLong(), floor(world.y * worldPx / cell).toLong())
        val kept = topInCell[key]
        if (kept == null || snapshot.rankAt(found[kept]) < snapshot.rankAt(index)) topInCell[key] = position
    }
    return topInCell.values.sortedBy { snapshot.rankAt(found[it]) }.map { position ->
        val index = found[position]
        val world = snapshot.worldAt(index)
        DiscoveryTileDot(
            x = ((world.x + shifts[position]) * worldPx - tileX * bitmapPx.toDouble()).toFloat(),
            y = (world.y * worldPx - tileY * bitmapPx.toDouble()).toFloat(),
            color = snapshot.colorAt(index),
        )
    }
}

private fun cellKey(x: Long, y: Long): Long = (x shl 32) xor (y and 0xffffffffL)

/** Deeper than either SDK goes; keeps tile counts inside an Int. */
private const val MAX_TILE_ZOOM = 30
