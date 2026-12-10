package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMapContentTest {
    // Synthetic coordinates: positive latitude is "mainland", negative is "other", zero is unclaimed.
    private val classify: (GeoPoint) -> TerritoryRegion? = { point ->
        when {
            point.latitude > 0 -> TerritoryRegion.MAINLAND_CHINA
            point.latitude < 0 -> TerritoryRegion.OTHER
            else -> null
        }
    }
    private val a = PilgrimagePoint("a", "A", GeoPoint(-1.0, 1.0))
    private val b = PilgrimagePoint("b", "B", GeoPoint(-2.0, 2.0))

    @Test
    fun stopsOnOneMapAreDrawnInSelectionOrderWithoutNumbers() {
        val content = requireNotNull(stopsMapContent(listOf(b, a), classify))
        assertEquals(MapProvider.GOOGLE, content.provider)
        assertEquals(listOf(b, a), content.stops)
        assertFalse(content.numbered)
        assertTrue(content.legs.isEmpty())
    }

    @Test
    fun stopsSpanningBothMapsOrAnUnclaimedPlaceAreNotDrawn() {
        val china = PilgrimagePoint("c", "C", GeoPoint(1.0, 1.0))
        val unclaimed = PilgrimagePoint("u", "U", GeoPoint(0.0, 1.0))
        assertNull(stopsMapContent(listOf(a, china), classify))
        assertNull(stopsMapContent(listOf(a, unclaimed), classify))
        assertNull(stopsMapContent(emptyList(), classify))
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
    fun aRouteWhoseLegsBelongToTheOtherMapIsNotDrawn() {
        val leg = leg(MapProvider.AMAP, CoordinateSystem.GCJ02)
        assertNull(routeMapContent(plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg, TravelMode.WALK)))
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
