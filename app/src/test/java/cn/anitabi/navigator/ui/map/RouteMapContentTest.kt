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
