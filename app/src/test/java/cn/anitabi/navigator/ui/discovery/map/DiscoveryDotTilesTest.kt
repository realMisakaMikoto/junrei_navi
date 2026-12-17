package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.VectorTileWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

/** Synthetic fixtures only. */
class DiscoveryDotTilesTest {
    @Test fun dotSizeGrowsFromCountryToStreetWithinItsBounds() {
        assertEquals(DiscoveryDotStyle(2.5f * 3, 1f * 3), discoveryDotStyle(2f, 3f))
        assertEquals(DiscoveryDotStyle(5f * 3, 1.5f * 3), discoveryDotStyle(18f, 3f))
        val middle = discoveryDotStyle(9f, 1f)
        assertTrue(middle.radiusPx in 2.5f..5f && middle.strokePx in 1f..1.5f)
    }

    @Test fun everyDotIsInExactlyTheTileThatContainsIt() {
        val inputs = List(300) { DiscoveryDotInput("p$it", 1, GeoPoint(-70.0 + it * .47, -175.0 + it * 1.17), it) }
        val source = source(inputs)
        val zoom = 4
        val tiles = 1 shl zoom
        val seen = (0 until tiles).flatMap { x -> (0 until tiles).map { y -> x to y } }
            .flatMap { (x, y) -> dots(source, x, y, zoom).map { it.color to (x to y) } }.groupBy({ it.first }, { it.second })
        for (input in inputs) {
            val world = input.displayCoordinate.toWorld()
            val expected = floor(world.x * tiles).toInt() to floor(world.y * tiles).toInt()
            assertEquals("dot ${input.id}", listOf(expected), seen[hex(input.colorArgb)])
        }
    }

    @Test fun aDotStandsWhereItsPlaceIsInTheTile() {
        val dot = dots(source(listOf(DiscoveryDotInput("a", 1, WorldPoint(.3, .7).toGeo(), 0xff0a0b0c.toInt()))), 1, 2, 2).single()
        // Tile (1, 2) of a four by four world starts at (.25, .5).
        assertEquals(.2 * VectorTileWriter.EXTENT, dot.x.toDouble(), 1.0)
        assertEquals(.8 * VectorTileWriter.EXTENT, dot.y.toDouble(), 1.0)
        assertEquals("#0a0b0c", dot.color)
    }

    @Test fun southernDotsDrawOverNorthernOnesAsTapsExpect() {
        val inputs = listOf(
            DiscoveryDotInput("south", 1, GeoPoint(34.0, 139.0), 1),
            DiscoveryDotInput("north", 1, GeoPoint(35.0, 139.0), 2),
            DiscoveryDotInput("middle", 1, GeoPoint(34.5, 139.0), 1),
        )
        // Zoom 5: far enough in for the three to stand apart.
        val drawn = dots(source(inputs), 28, 12, 5)
        assertEquals(listOf(hex(2), hex(1), hex(1)), drawn.map { it.color })
        assertEquals(drawn.map { it.y }.sorted(), drawn.map { it.y })
    }

    @Test fun placesOnTileEdgesAreDrawnOnce() {
        val inputs = listOf(
            DiscoveryDotInput("origin", 1, GeoPoint(0.0, 0.0), 100),
            DiscoveryDotInput("east", 1, GeoPoint(0.0, 180.0), 101),
            DiscoveryDotInput("west", 1, GeoPoint(0.0, -180.0), 102),
        )
        val source = source(inputs)
        for (zoom in 0..4) {
            val all = (0 until (1 shl zoom)).flatMap { x -> (0 until (1 shl zoom)).flatMap { y -> dots(source, x, y, zoom) } }
            assertEquals("zoom $zoom", inputs.map { hex(it.colorArgb) }.sorted(), all.map { it.color }.sorted())
        }
    }

    @Test fun crowdedCellsKeepOnlyTheTopDotUntilTheMapIsCloseEnough() {
        val inputs = List(50) { DiscoveryDotInput("same$it", 1, GeoPoint(35.0, 139.0), it) } +
            DiscoveryDotInput("lower", 1, GeoPoint(34.9999, 139.0), 999)
        val source = source(inputs)
        val world = GeoPoint(35.0, 139.0).toWorld()
        fun colors(zoom: Int) = dots(source, floor(world.x * (1 shl zoom)).toInt(), floor(world.y * (1 shl zoom)).toInt(), zoom).map { it.color }
        // The southern dot is drawn last, so it is the one kept on top.
        assertEquals(listOf(hex(999)), colors(6))
        // Eleven metres apart: two dots on a street. On one spot the last id is on top, as for taps.
        assertEquals(listOf(hex(9), hex(999)), colors(18))
    }

    @Test fun emptyAndOutOfRangeTilesHaveNoDots() {
        val source = source(listOf(DiscoveryDotInput("a", 1, GeoPoint(35.0, 139.0), 1)))
        assertNull(source.tile(0, 0, 3))
        assertNull(source.tile(0, 0, -1))
        assertNull(source.tile(0, -1, 3))
        assertNull(source.tile(8, 3, 3))
    }

    private fun source(inputs: List<DiscoveryDotInput>) = DiscoveryDotSource(DiscoveryDotSnapshot.build(inputs), strokeColor = 0)
    private fun hex(color: Int) = "#%06x".format(color and 0xffffff)
    private fun dots(source: DiscoveryDotSource, x: Int, y: Int, zoom: Int): List<TileDot> =
        source.tile(x, y, zoom)?.let(::readDotTile).orEmpty()
}
