package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor
import kotlin.math.pow

/** Synthetic fixtures only. */
class DiscoveryDotTilesTest {
    private val px = 256

    @Test fun dotSizeGrowsFromCountryToStreetWithinItsBounds() {
        assertEquals(DiscoveryDotStyle(2.5f * 3, 1f * 3), discoveryDotStyle(2f, 3f))
        assertEquals(DiscoveryDotStyle(5f * 3, 1.5f * 3), discoveryDotStyle(18f, 3f))
        val middle = discoveryDotStyle(9f, 1f)
        assertTrue(middle.radiusPx in 2.5f..5f && middle.strokePx in 1f..1.5f)
    }

    @Test fun everyCentreFallsInExactlyTheTileThatContainsIt() {
        val inputs = List(300) { DiscoveryDotInput("p$it", 1, GeoPoint(-70.0 + it * .47, -175.0 + it * 1.17), it) }
        val snapshot = DiscoveryDotSnapshot.build(inputs)
        val zoom = 4
        val tiles = 2.0.pow(zoom)
        for (input in inputs) {
            val world = input.displayCoordinate.toWorld()
            val expectedX = floor(world.x * tiles).toInt()
            val expectedY = floor(world.y * tiles).toInt()
            val inside = (0 until 16).flatMap { x -> (0 until 16).map { y -> x to y } }.filter { (x, y) ->
                discoveryTileDots(snapshot, x, y, zoom, px, .01f).any { it.color == input.colorArgb && it.x in 0f..<px.toFloat() && it.y in 0f..<px.toFloat() }
            }
            assertEquals("dot ${input.id}", listOf(expectedX to expectedY), inside)
        }
    }

    @Test fun edgeDotsReachIntoNeighboursInTheSameOrder() {
        val zoom = 2
        // Two dots straddling the vertical edge between tiles (1, 1) and (2, 1), one above the other.
        val edge = WorldPoint(.5, .3).toGeo()
        val inputs = listOf(
            DiscoveryDotInput("north", 1, GeoPoint(edge.latitude + 1.0, edge.longitude - .05), 1),
            DiscoveryDotInput("south", 1, GeoPoint(edge.latitude - 1.0, edge.longitude + .05), 2),
        )
        val snapshot = DiscoveryDotSnapshot.build(inputs)
        val left = discoveryTileDots(snapshot, 1, 1, zoom, px, 6f)
        val right = discoveryTileDots(snapshot, 2, 1, zoom, px, 6f)
        assertEquals(listOf(1, 2), left.map { it.color })
        assertEquals(listOf(1, 2), right.map { it.color })
        assertEquals(left[0].x - px, right[0].x, .001f)
    }

    @Test fun dotsAcrossTheAntimeridianReachTheEdgeTiles() {
        val snapshot = DiscoveryDotSnapshot.build(listOf(DiscoveryDotInput("east", 1, GeoPoint(0.0, 179.99), 5)))
        val west = discoveryTileDots(snapshot, 0, 1, 1, px, 8f)
        assertEquals(listOf(5), west.map { it.color })
        assertTrue(west.single().x < 0f)
        // A wrapped tile index is the same tile.
        assertEquals(discoveryTileDots(snapshot, 1, 1, 1, px, 8f), discoveryTileDots(snapshot, 3, 1, 1, px, 8f))
        assertTrue(discoveryTileDots(snapshot, 0, 2, 1, px, 8f).isEmpty())
    }

    @Test fun crowdedCellsKeepOnlyTheTopDot() {
        val inputs = List(50) { DiscoveryDotInput("same$it", 1, GeoPoint(35.0, 139.0), it) } +
            DiscoveryDotInput("lower", 1, GeoPoint(34.99999, 139.0), 999)
        val snapshot = DiscoveryDotSnapshot.build(inputs)
        val world = GeoPoint(35.0, 139.0).toWorld()
        val zoom = 6
        val dots = discoveryTileDots(snapshot, floor(world.x * 64).toInt(), floor(world.y * 64).toInt(), zoom, px, 6f)
        // The southern dot is drawn last, so it is the one kept on top.
        assertEquals(listOf(999), dots.map { it.color })
    }

    @Test fun emptyAndOutOfRangeTilesHaveNoDots() {
        val snapshot = DiscoveryDotSnapshot.build(listOf(DiscoveryDotInput("a", 1, GeoPoint(35.0, 139.0), 1)))
        assertTrue(discoveryTileDots(snapshot, 0, 0, 3, px, 6f).isEmpty())
        assertTrue(discoveryTileDots(snapshot, 0, 0, -1, px, 6f).isEmpty())
        assertTrue(discoveryTileDots(snapshot, 0, -1, 3, px, 6f).isEmpty())
    }
}
