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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RouteGeometryTest {
    private val from = GeoPoint(10.0, 20.0)
    private val to = GeoPoint(11.0, 21.0)

    @Test
    fun `legs of the trip provider are drawn`() {
        MapProvider.entries.forEach { provider ->
            assertNull(routeGeometryMismatch(plan(provider, leg(provider))))
        }
    }

    @Test
    fun `trips on Japanese public transport accept rides and walks planned by Google`() {
        assertNull(routeGeometryMismatch(plan(MapProvider.TRANSITOUS, leg(MapProvider.GOOGLE))))
        assertNull(routeGeometryMismatch(plan(MapProvider.TRANSITOUS, leg(MapProvider.GOOGLE, TravelMode.TRANSIT))))
        assertNotNull(routeGeometryMismatch(plan(MapProvider.TRANSITOUS, leg(MapProvider.GOOGLE, TravelMode.DRIVE))))
    }

    @Test
    fun `an AMap trip accepts Baidu legs in every mode, and nobody else gets that exception`() {
        TravelMode.entries.forEach { mode ->
            assertNull(routeGeometryMismatch(plan(MapProvider.AMAP, leg(MapProvider.BAIDU, mode))))
            assertNotNull(routeGeometryMismatch(plan(MapProvider.GOOGLE, leg(MapProvider.BAIDU, mode))))
            assertNotNull(routeGeometryMismatch(plan(MapProvider.TRANSITOUS, leg(MapProvider.BAIDU, mode))))
        }
        assertNotNull(routeGeometryMismatch(plan(MapProvider.BAIDU, leg(MapProvider.AMAP))))
    }

    @Test
    fun `a leg from another provider is refused`() {
        assertNotNull(routeGeometryMismatch(plan(MapProvider.GOOGLE, leg(MapProvider.AMAP))))
        assertNotNull(routeGeometryMismatch(plan(MapProvider.AMAP, leg(MapProvider.GOOGLE))))
        assertNotNull(routeGeometryMismatch(plan(MapProvider.GOOGLE, leg(MapProvider.TRANSITOUS))))
    }

    private fun leg(provider: MapProvider, mode: TravelMode = TravelMode.WALK) = TourLeg(
        from = from,
        to = to,
        mode = mode,
        geometry = listOf(from, to),
        steps = emptyList(),
        distanceMeters = 1.0,
        durationSeconds = 1.0,
        source = provider.name,
        provider = provider,
        coordinateSystem = CoordinateSystem.WGS84,
    )

    private fun plan(provider: MapProvider, leg: TourLeg) = TourPlan(
        id = "tour",
        anime = Anime(1L, "Anime"),
        selectedPoints = listOf(PilgrimagePoint("a", "A", from), PilgrimagePoint("b", "B", to)),
        orderedPoints = listOf(PilgrimagePoint("a", "A", from), PilgrimagePoint("b", "B", to)),
        legs = listOf(leg),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 1.0,
        attribution = emptyList(),
        mapProvider = provider,
        coordinateSystem = CoordinateSystem.WGS84,
        regionDataVersion = "test",
    )
}
