package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMapContentTest {
    private val a = PilgrimagePoint("a", "A", GeoPoint(-1.0, 1.0))
    private val b = PilgrimagePoint("b", "B", GeoPoint(-2.0, 2.0))

    @Test
    fun navigationTapsPreferTheNearestMarkerAndKeepCoincidentStopsInDrawingOrder() {
        val content = RouteMapContent(listOf(a, b), reachedIds = setOf(a.id))
        assertEquals(listOf(0, 1), content.stopsAtTap(24f) { if (it == 0) 1f else 20f })
        assertEquals(listOf(1, 0), content.stopsAtTap(24f) { 0f })
        assertEquals(listOf(0), content.stopsAtTap(24f) { if (it == 0) 24f else 25f })
        assertTrue(content.stopsAtTap(24f) { 30f }.isEmpty())
    }

    @Test
    fun stopsAreDrawnInSelectionOrderWithoutNumbers() {
        val content = requireNotNull(stopsMapContent(listOf(b, a)))
        assertEquals(listOf(b, a), content.stops)
        assertFalse(content.numbered)
        assertTrue(content.legs.isEmpty())
    }

    @Test
    fun stopsInEveryRegionShareTheOneMap() {
        val china = PilgrimagePoint("c", "C", GeoPoint(1.0, 1.0))
        assertEquals(listOf(a, china), stopsMapContent(listOf(a, china))?.stops)
        assertNull(stopsMapContent(emptyList()))
    }

    @Test
    fun aMatchingRouteKeepsItsOrderLegsAndNumbers() {
        val leg = leg(MapProvider.GOOGLE, CoordinateSystem.WGS84)
        val content = requireNotNull(routeMapContent(plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg, TravelMode.TRANSIT)))
        assertEquals(listOf(b, a), content.stops)
        assertEquals(listOf(leg), content.legs)
        assertTrue(content.numbered)
        assertTrue(content.transit)
    }

    /** Walk, ride, walk to a place, and the same again to the next one. */
    private val twoParts = listOf(null, "a", null, "b").mapIndexed { index, place ->
        leg(MapProvider.GOOGLE, CoordinateSystem.WGS84).copy(
            mode = if (index % 2 == 0) TravelMode.WALK else TravelMode.TRANSIT,
            transit = TransitLegDetails("RAIL", "线路$index", lineColor = "#d61572").takeIf { index % 2 == 1 },
            destinationPointId = place,
        )
    }
    private val colors = RouteColors(way = 1, quiet = 2, stopFill = 3, stopText = 4, isDark = false)

    @Test
    fun onlyTheWayToTheNextPlaceCountsAndTheRestStepsBack() {
        val content = RouteMapContent(listOf(a, b), twoParts, transit = true)

        assertEquals(List(4) { RoutePart.PLAIN }, content.parts(legUnderWay = null))
        assertEquals(listOf(RoutePart.AHEAD, RoutePart.NEXT, RoutePart.LATER, RoutePart.LATER), content.parts(0))
        assertEquals(listOf(RoutePart.PASSED, RoutePart.PASSED, RoutePart.PASSED, RoutePart.AHEAD), content.parts(3))
        assertEquals("all is done", List(4) { RoutePart.PASSED }, content.parts(4))
        val home = content.copy(legs = twoParts.map { it.copy(destinationPointId = null) })
        assertEquals("the way home has no place", listOf(RoutePart.AHEAD) + List(3) { RoutePart.NEXT }, home.parts(0))
    }

    @Test
    fun aRideHasTheColourOfItsLineAndTheWayIsBlue() {
        val content = RouteMapContent(listOf(a, b), twoParts, transit = true)
        val (walk, ride) = twoParts

        listOf(RoutePart.PLAIN, RoutePart.AHEAD, RoutePart.NEXT).forEach { part ->
            assertEquals(colors.way, content.colorOf(walk, part, colors))
            assertEquals(0xFFD61572.toInt(), content.colorOf(ride, part, colors))
        }
        listOf(RoutePart.PASSED, RoutePart.LATER).forEach { part ->
            assertEquals(listOf(colors.quiet, colors.quiet), listOf(walk, ride).map { content.colorOf(it, part, colors) })
        }
        val bus = ride.copy(transit = TransitLegDetails("BUS", "12路"))
        assertEquals(colors.way, content.copy(legs = listOf(bus)).colorOf(bus, RoutePart.PLAIN, colors))
    }

    @Test
    fun stopsReachedBeforeANewRouteKeepTheirNumbers() {
        val leg = leg(MapProvider.GOOGLE, CoordinateSystem.WGS84)
        val replanned = plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg, TravelMode.WALK).copy(orderedPoints = listOf(a))

        // b was reached, then the rest was planned again from where the user stood: a is stop 2.
        assertEquals(2, requireNotNull(routeMapContent(replanned, completedIds = setOf("b"))).firstNumber)
        assertEquals(2, firstStopNumber(replanned, setOf("b")))
        // Before any new route every stop is still in the order and counts from 1.
        val whole = plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg, TravelMode.WALK)
        assertEquals(1, requireNotNull(routeMapContent(whole, completedIds = setOf("b"))).firstNumber)
        assertEquals(1, requireNotNull(routeMapContent(whole)).firstNumber)
        // An id that is not one of the trip's places does not count.
        assertEquals(1, firstStopNumber(replanned, setOf("gone")))
    }

    /** The list of a trip on the way or in "my trips" tells every place, so its map shows every place. */
    @Test
    fun theMapOfATripKeepsThePlacesReachedBeforeANewRoute() {
        val leg = leg(MapProvider.GOOGLE, CoordinateSystem.WGS84)
        val c = PilgrimagePoint("c", "C", GeoPoint(-3.0, 3.0))
        val replanned = plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg, TravelMode.TRANSIT)
            .copy(selectedPoints = listOf(a, b, c), orderedPoints = listOf(c))

        val onTheWay = requireNotNull(tripMapContent(replanned, completedIds = linkedSetOf("b", "a")))
        assertEquals("in the order they were reached in", listOf(b, a, c), onTheWay.stops)
        assertEquals("numbered as in the list", 1, onTheWay.firstNumber)
        assertEquals("the way is the one still ahead", listOf(leg), onTheWay.legs)
        assertEquals("the reached ones lie at the bottom", c, onTheWay.stops[onTheWay.stopLevels().withIndex().maxBy { it.value }.index])

        val finished = requireNotNull(tripMapContent(replanned.copy(legs = emptyList()), linkedSetOf("b", "a", "c")))
        val opening = finished.overview(ahead = IntRange.EMPTY, MapInsetsPx(0, 0, 0, 0))
        assertEquals("opened later, with no route in hand, it shows them all", listOf(b, a, c).map(PilgrimagePoint::coordinate), opening.places)

        val foreign = replanned.copy(legs = listOf(leg(MapProvider.AMAP, CoordinateSystem.WGS84)))
        assertNull("a route that is not drawn stays that way", tripMapContent(foreign, linkedSetOf("b")))
    }

    /** After a new route on the way only the last leg is in hand when the trip is over. */
    @Test
    fun whereNobodyIsLedAlongTheRouteTheFrameHoldsEveryPlace() {
        val toTheLast = leg(MapProvider.GOOGLE, CoordinateSystem.WGS84)
        val c = PilgrimagePoint("c", "C", GeoPoint(-3.0, 3.0))
        val trip = plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, toTheLast, TravelMode.TRANSIT)
            .copy(selectedPoints = listOf(c, a, b), orderedPoints = listOf(b))
        val content = requireNotNull(tripMapContent(trip, linkedSetOf("c", "a", "b")))
        fun frameWith(ahead: IntRange) = content.overview(ahead, MapInsetsPx(0, 0, 0, 0))

        assertEquals(setOf(a, b, c).map(PilgrimagePoint::coordinate).toSet(), frameWith(IntRange.EMPTY).places.toSet())
        assertEquals("on the way it is the way ahead", toTheLast.geometry, frameWith(0..0).places)
    }

    @Test
    fun whereStopsOverlapTheNextOneIsOnTopAndTheReachedOnesAreAtTheBottom() {
        assertEquals("nothing reached yet: 1 covers 2, 2 covers 3", "a b c d", fromTheTop(reached = emptySet()))
        assertEquals("the next is 2, and it covers the later ones", "b c d a", fromTheTop(reached = setOf("a")))
        assertEquals("the one reached last lies above the ones before it", "d c b a", fromTheTop(reached = setOf("a", "b", "c")))
        assertEquals("with a map app the places can be ticked off in any order", "a c d b", fromTheTop(reached = setOf("b")))
    }

    /** The stops of a trip through a, b, c and d, the one drawn over all others first. */
    private fun fromTheTop(reached: Set<String>): String {
        val stops = listOf("a", "b", "c", "d").map { PilgrimagePoint(it, it, a.coordinate) }
        val plan = plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg(MapProvider.GOOGLE, CoordinateSystem.WGS84), TravelMode.WALK)
            .copy(selectedPoints = stops, orderedPoints = stops)
        val levels = requireNotNull(routeMapContent(plan, reached)).stopLevels()
        assertEquals("no two share a level", stops.size, levels.toSet().size)
        return stops.indices.sortedByDescending(levels::get).joinToString(" ") { stops[it].id }
    }

    @Test
    fun aRouteWhoseLegsBelongToAnotherProviderIsNotDrawn() {
        val leg = leg(MapProvider.AMAP, CoordinateSystem.WGS84)
        assertNull(routeMapContent(plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg, TravelMode.WALK)))
    }

    @Test
    fun anAmapRouteIsDrawnOnTheSameMap() {
        val wgs84 = leg(MapProvider.AMAP, CoordinateSystem.WGS84)
        assertTrue(routeMapContent(plan(MapProvider.AMAP, CoordinateSystem.WGS84, wgs84, TravelMode.WALK)) != null)
    }

    private fun leg(provider: MapProvider, crs: CoordinateSystem) = TourLeg(
        from = a.coordinate,
        to = b.coordinate,
        mode = TravelMode.WALK,
        geometry = listOf(a.coordinate, b.coordinate),
        steps = emptyList(),
        distanceMeters = 1.0,
        durationSeconds = 1.0,
        source = provider.name,
        provider = provider,
        coordinateSystem = crs,
    )

    private fun plan(provider: MapProvider, crs: CoordinateSystem, leg: TourLeg, mode: TravelMode) = TourPlan(
        id = "tour",
        anime = Anime(1L, "Anime"),
        selectedPoints = listOf(a, b),
        orderedPoints = listOf(b, a),
        legs = listOf(leg),
        mode = mode,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 1.0,
        attribution = emptyList(),
        mapProvider = provider,
        coordinateSystem = crs,
        regionDataVersion = "test",
    )
}
