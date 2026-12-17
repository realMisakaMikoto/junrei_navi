package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Color
import cn.anitabi.navigator.ui.map.VectorTileWriter
import kotlin.math.floor

/** Dot size on screen: a small speck for a country, a comfortable spot on a street. */
internal data class DiscoveryDotStyle(val radiusPx: Float, val strokePx: Float) {
    val outerRadiusPx: Float get() = radiusPx + strokePx
}

/** Between these zooms, on Google's scale, dots grow evenly; outside them they keep their size. */
internal const val DOT_SMALL_ZOOM = 4f
internal const val DOT_LARGE_ZOOM = 14f
internal const val DOT_SMALL_RADIUS_DP = 2.5f
internal const val DOT_LARGE_RADIUS_DP = 5f
internal const val DOT_SMALL_STROKE_DP = 1f
internal const val DOT_LARGE_STROKE_DP = 1.5f

/** What the map's dot layer draws at [zoom], for telling which dot a tap is on. */
internal fun discoveryDotStyle(zoom: Float, density: Float): DiscoveryDotStyle {
    val t = ((zoom - DOT_SMALL_ZOOM) / (DOT_LARGE_ZOOM - DOT_SMALL_ZOOM)).coerceIn(0f, 1f)
    val radius = DOT_SMALL_RADIUS_DP + (DOT_LARGE_RADIUS_DP - DOT_SMALL_RADIUS_DP) * t
    val stroke = DOT_SMALL_STROKE_DP + (DOT_LARGE_STROKE_DP - DOT_SMALL_STROKE_DP) * t
    return DiscoveryDotStyle(radius * density, stroke * density)
}

/** White on the light map, near-black on the dark one, so overlapping dots stay countable. */
internal fun discoveryDotStrokeColor(dark: Boolean): Int = if (dark) Color.rgb(30, 30, 32) else Color.WHITE

/** The layer in every dot tile, and the property with a dot's fill as `#rrggbb`. */
internal const val DOT_TILE_LAYER = "dots"
internal const val DOT_COLOR_PROPERTY = "color"

/**
 * Serves one set of dots as vector tiles. Tiles are asked for on the map's HTTP threads while the
 * map keeps changing, so nothing here may change after creation.
 */
internal class DiscoveryDotSource(val snapshot: DiscoveryDotSnapshot, val strokeColor: Int) {
    /**
     * The dots of one tile, the top one last, or `null` when it has none. The map draws a dot whole
     * even where it crosses the tile's edge, so every dot belongs to exactly one tile. Of dots
     * crowded into one cell, a fraction of a dot wide, only the top one is kept: the others would
     * show as nothing but rings, which turned a dense city white.
     */
    fun tile(x: Int, y: Int, zoom: Int): ByteArray? {
        if (zoom !in 0..MAX_TILE_ZOOM) return null
        val count = 1 shl zoom
        if (x !in 0 until count || y !in 0 until count) return null
        val tiles = count.toDouble()
        val found = ArrayList<Int>()
        snapshot.query(x / tiles, (x + 1) / tiles, y / tiles, (y + 1) / tiles, found)
        found.sortByDescending(snapshot::rankAt)
        val cell = cellUnits(zoom)
        val taken = HashSet<Int>(found.size)
        val kept = ArrayList<TilePoint>(found.size)
        found.forEach { index ->
            val world = snapshot.worldAt(index)
            val localX = inTile(world.x, tiles, x)
            val localY = inTile(world.y, tiles, y)
            // The query includes both edges; a dot on one belongs to the tile that starts there.
            val inside = localX in 0 until VectorTileWriter.EXTENT && localY in 0 until VectorTileWriter.EXTENT
            if (inside && taken.add(localX / cell * VectorTileWriter.EXTENT + localY / cell)) {
                kept += TilePoint(localX, localY, snapshot.colorAt(index))
            }
        }
        val tile = VectorTileWriter(DOT_TILE_LAYER, DOT_COLOR_PROPERTY)
        kept.asReversed().forEach { tile.point(it.x, it.y, hexColor(it.color)) }
        return tile.bytes()
    }

    private class TilePoint(val x: Int, val y: Int, val color: Int)

    /** A tile of MapLibre's zoom shows Google's next zoom, the scale of the dot sizes. */
    private fun cellUnits(zoom: Int): Int {
        val radiusDp = discoveryDotStyle(zoom + 1f, density = 1f).outerRadiusPx
        return (radiusDp * CELL_IN_RADII * VectorTileWriter.EXTENT / TILE_SIDE_DP).toInt().coerceAtLeast(1)
    }

    private fun inTile(world: Double, tiles: Double, tile: Int): Int =
        floor((world.coerceAtMost(LAST_WORLD) * tiles - tile) * VectorTileWriter.EXTENT).toInt()

    private fun hexColor(argb: Int): String = "#" + (argb and 0xffffff).toString(16).padStart(6, '0')

    private companion object {
        /** At the tile's own zoom; twice this just before the next zoom's tiles take over. */
        const val CELL_IN_RADII = .35f
        const val TILE_SIDE_DP = 512

        /** Just inside the world's far edge, so a place at 180° east has a tile too. */
        const val LAST_WORLD = 1.0 - 1e-12

        /** Deeper than the map goes; keeps tile counts inside an Int. */
        const val MAX_TILE_ZOOM = 30
    }
}
