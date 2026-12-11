package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic fixtures only. */
class DiscoveryDotSnapshotTest {
    private fun dot(id: String, subject: Long, lat: Double, lon: Double, color: Int = 0x426b62) =
        DiscoveryDotInput(id, subject, GeoPoint(lat, lon), color)

    @Test fun southernDotsDrawOnTopAndTiesFallBackToTheId() {
        val snapshot = DiscoveryDotSnapshot.build(listOf(
            dot("b", 1, 35.0, 139.0), dot("a", 1, 35.0, 139.0), dot("north", 1, 36.0, 139.0), dot("south", 1, 34.0, 139.0),
        ))
        val rank = { id: String -> snapshot.rankAt(requireNotNull(snapshot.indexOf(id))) }
        assertTrue(rank("north") < rank("a"))
        assertTrue(rank("a") < rank("b"))
        assertTrue(rank("b") < rank("south"))
    }

    @Test fun signatureIgnoresOrderButNotPositionsOrColours() {
        val inputs = listOf(dot("a", 1, 35.0, 139.0), dot("b", 2, 34.0, 135.0))
        val base = DiscoveryDotSnapshot.signatureOf(inputs)
        assertEquals(base, DiscoveryDotSnapshot.signatureOf(inputs.reversed()))
        assertEquals(base, DiscoveryDotSnapshot.build(inputs).signature)
        assertNotEquals(base, DiscoveryDotSnapshot.signatureOf(listOf(inputs[0], dot("b", 2, 34.0, 135.0001))))
        assertNotEquals(base, DiscoveryDotSnapshot.signatureOf(listOf(inputs[0], dot("b", 2, 34.0, 135.0, color = 1))))
        assertNotEquals(base, DiscoveryDotSnapshot.signatureOf(inputs.take(1)))
    }

    @Test fun eachWorkIsRepresentedByItsPointNearestTheMiddle() {
        val snapshot = DiscoveryDotSnapshot.build(listOf(
            dot("edge-w", 7, 35.0, 130.0), dot("middle", 7, 35.0, 135.0), dot("edge-e", 7, 35.0, 140.0),
            dot("alone", 8, 43.0, 141.0),
        ))
        assertEquals(mapOf(7L to "middle", 8L to "alone"), snapshot.representatives)
    }

    @Test fun stripQueryReturnsExactlyThePointsInTheBox() {
        val inputs = List(400) { dot("p$it", it % 5L, -60.0 + (it % 20) * 6, -170.0 + (it / 20) * 17) }
        val snapshot = DiscoveryDotSnapshot.build(inputs)
        val from = GeoPoint(20.0, -40.0).toWorld()
        val to = GeoPoint(-20.0, 60.0).toWorld()
        val found = ArrayList<Int>().also { snapshot.query(from.x, to.x, from.y, to.y, it) }.map { snapshot.ids[it] }.toSet()
        val expected = inputs.filter { it.displayCoordinate.latitude in -20.0..20.0 && it.displayCoordinate.longitude in -40.0..60.0 }
            .map { it.id }.toSet()
        assertEquals(expected, found)
    }

    @Test fun emptySnapshotAnswersNothing() {
        val found = ArrayList<Int>().also { DiscoveryDotSnapshot.EMPTY.query(0.0, 1.0, 0.0, 1.0, it) }
        assertTrue(found.isEmpty())
        assertTrue(DiscoveryDotSnapshot.EMPTY.representatives.isEmpty())
    }
}
