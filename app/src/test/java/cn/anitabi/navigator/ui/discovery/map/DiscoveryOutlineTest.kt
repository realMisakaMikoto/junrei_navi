package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.map.RingVertex
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Polygon

/** Synthetic coordinates; a tenth of a degree of latitude is about 11 km. */
class DiscoveryOutlineTest {
    private fun RingVertex.geo() = GeoPoint(latitude, (longitude + 180).mod(360.0) - 180)

    /** Whether the closed [ring] goes around [point], on this or the next copy of the world. */
    private fun surrounds(ring: List<RingVertex>, point: GeoPoint): Boolean = listOf(0.0, 360.0).any { turn ->
        val x = point.longitude + turn
        ring.zipWithNext().count { (a, b) ->
            (a.latitude > point.latitude) != (b.latitude > point.latitude) &&
                x < (b.longitude - a.longitude) * (point.latitude - a.latitude) / (b.latitude - a.latitude) + a.longitude
        } % 2 == 1
    }

    private fun signedArea(ring: List<RingVertex>): Double =
        ring.zipWithNext().sumOf { (a, b) -> (b.longitude - a.longitude) * (b.latitude + a.latitude) } / 2

    /** The veil's own edge first, then its holes. */
    private fun veilRings(rings: List<List<RingVertex>>): List<List<RingVertex>> =
        (outlineVeil(rings).features()!!.single().geometry() as Polygon).coordinates()
            .map { ring -> ring.map { RingVertex(it.latitude(), it.longitude()) } }

    @Test fun noPlacesNoRing() {
        assertEquals(emptyList<List<RingVertex>>(), discoveryOutline(emptyList()))
        assertTrue(outlineVeil(emptyList()).features()!!.isEmpty())
        assertTrue(outlineLines(emptyList()).features()!!.isEmpty())
    }

    @Test fun onePlaceGetsACircleOfAKilometre() {
        for (place in listOf(GeoPoint(35.0, 135.0), GeoPoint(0.0, 0.0), GeoPoint(-64.0, -150.0))) {
            val ring = discoveryOutline(listOf(place, place)).single()
            assertEquals(ring.first(), ring.last())
            ring.forEach { assertEquals(OUTLINE_MARGIN_METERS, TourOptimizer.haversineMeters(place, it.geo()), 10.0) }
        }
    }

    @Test fun twoPlacesShareOneRingWithRoomAroundBoth() {
        val places = listOf(GeoPoint(35.0, 135.0), GeoPoint(35.05, 135.05))
        val ring = discoveryOutline(places).single()
        places.forEach { place ->
            assertTrue(surrounds(ring, place))
            assertTrue(ring.all { TourOptimizer.haversineMeters(place, it.geo()) > 990.0 })
        }
    }

    @Test fun placesLinkedStepByStepShareOneRingAndDistantOnesDoNot() {
        val chain = List(6) { GeoPoint(35.0 + it * 0.1, 135.0) }
        val far = GeoPoint(36.5, 135.0)
        val rings = discoveryOutline(chain + far)
        assertEquals(2, rings.size)
        assertEquals(1, rings.count { ring -> chain.all { surrounds(ring, it) } })
        assertEquals(1, rings.count { surrounds(it, far) })
    }

    @Test fun aWideAreaGetsMoreRoom() {
        val chain = List(11) { GeoPoint(35.0 + it * 0.1, 135.0) }
        val ring = discoveryOutline(chain).single()
        val room = TourOptimizer.haversineMeters(chain.last(), ring.maxBy { it.latitude }.geo())
        assertTrue("room $room", room in 5_000.0..8_000.0)
    }

    @Test fun aSmallAreaGetsMoreRoomInAWideView() {
        val spot = GeoPoint(35.0, 135.0)
        fun roomBeside(other: GeoPoint): Double {
            val ring = discoveryOutline(listOf(spot, other)).single { surrounds(it, spot) }
            return TourOptimizer.haversineMeters(spot, ring.maxBy { it.latitude }.geo())
        }
        assertEquals(3_300.0, roomBeside(GeoPoint(36.0, 135.0)), 100.0)
        // Never so much that two areas meet because of it.
        assertEquals(OUTLINE_GAP_METERS / 2, roomBeside(GeoPoint(43.0, 141.0)), 10.0)
        assertEquals(2, discoveryOutline(listOf(spot, GeoPoint(35.14, 135.0), GeoPoint(43.0, 141.0))).count { it.maxOf { v -> v.latitude } < 40 })
    }

    @Test fun areasWhoseRingsWouldMeetShareOne() {
        // A V of places and one more between its arms: further than the gap from all of them, yet
        // inside the ring that goes around the V.
        val left = List(8) { GeoPoint(35.0 + it * 0.1, 135.0 - it * 0.1) }
        val right = List(8) { GeoPoint(35.0 + it * 0.1, 135.0 + it * 0.1) }
        val inside = GeoPoint(35.6, 135.0)
        assertTrue((left + right).all { TourOptimizer.haversineMeters(it, inside) > OUTLINE_GAP_METERS })
        val ring = discoveryOutline(left + right + inside).single()
        (left + right + inside).forEach { assertTrue(surrounds(ring, it)) }
    }

    @Test fun anAreaAcrossTheDateLineStaysInOnePiece() {
        val places = listOf(GeoPoint(10.0, 179.97), GeoPoint(10.0, -179.97), GeoPoint(10.02, 179.99))
        val ring = discoveryOutline(places).single()
        places.forEach { assertTrue(surrounds(ring, it)) }
        assertTrue(ring.zipWithNext().all { (a, b) -> abs(a.longitude - b.longitude) < 1 })
        assertTrue(ring.maxOf { it.longitude } > 180)
    }

    @Test fun theVeilHasOneHoleForEachRingWoundTheOtherWay() {
        val rings = discoveryOutline(listOf(GeoPoint(35.0, 135.0), GeoPoint(43.0, 141.0)))
        val all = veilRings(rings)
        val world = all.first()
        assertEquals(rings.size, all.size - 1)
        rings.zip(all.drop(1)).forEach { (ring, hole) ->
            assertEquals(signedArea(ring), signedArea(hole), 1e-9)
            assertTrue(signedArea(world) * signedArea(hole) < 0)
        }
        assertEquals(-180.0, world.minOf { it.longitude }, 0.0)
        assertEquals(180.0, world.maxOf { it.longitude }, 0.0)
        val lines = outlineLines(rings).features()!!.map { (it.geometry() as LineString).coordinates().size }
        assertEquals(rings.map { it.size }, lines)
    }

    @Test fun aHoleAcrossTheDateLineIsCutInTwo() {
        val rings = discoveryOutline(listOf(GeoPoint(10.0, 179.999)))
        val pieces = cutAtDateLine(rings.single())
        assertEquals(2, pieces.size)
        pieces.forEach { piece ->
            assertEquals(piece.first(), piece.last())
            assertTrue(piece.all { it.longitude > -180 && it.longitude < 180 })
        }
        assertEquals(signedArea(rings.single()), pieces.sumOf(::signedArea), 1e-6)
        assertEquals(3, veilRings(rings).size)
    }

    @Test fun ringsNeverOverlapAndLeaveNoPlaceOut() {
        val random = Random(7)
        val scattered = List(400) { GeoPoint(34.0 + random.nextDouble() * 4, 134.0 + random.nextDouble() * 6) }
        val city = List(4_600) { GeoPoint(35.6 + random.nextDouble() * 0.2, 139.6 + random.nextDouble() * 0.2) }
        val rings = discoveryOutline(scattered + city)
        assertTrue(rings.size > 1)
        (scattered + city.take(400)).forEach { place -> assertEquals(1, rings.count { surrounds(it, place) }) }
        rings.forEachIndexed { index, ring ->
            rings.drop(index + 1).forEach { other ->
                assertFalse(ring.any { surrounds(other, it.geo()) } || other.any { surrounds(ring, it.geo()) })
            }
        }
    }

    @Test fun theAreaAroundTheCameraIsAboutAPhoneWide() {
        val bounds = boundsAround(DiscoveryCameraPosition(GeoPoint(35.0, 135.0), 10f))
        assertTrue(bounds.contains(GeoPoint(35.0, 135.25)) && bounds.contains(GeoPoint(35.2, 135.0)))
        assertFalse(bounds.contains(GeoPoint(35.0, 135.3)) || bounds.contains(GeoPoint(35.3, 135.0)))
        assertTrue(boundsAround(DiscoveryCameraPosition(GeoPoint(0.0, 179.9), 10f)).contains(GeoPoint(0.0, -179.9)))
        assertTrue(boundsAround(DiscoveryCameraPosition(GeoPoint(0.0, 0.0), 0f)).contains(GeoPoint(80.0, 179.0)))
    }
}
