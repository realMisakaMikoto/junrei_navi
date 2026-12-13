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
    fun `WGS84 legs of the trip provider are drawn`() {
        listOf(MapProvider.GOOGLE, MapProvider.AMAP).forEach { provider ->
            assertNull(routeGeometryMismatch(plan(provider, CoordinateSystem.WGS84, leg(provider, CoordinateSystem.WGS84))))
        }
    }

    @Test
    fun `placeholder legs without geometry do not constrain the coordinate system`() {
        val placeholder = plan(MapProvider.AMAP, CoordinateSystem.GCJ02,
            leg(MapProvider.AMAP, CoordinateSystem.GCJ02, geometry = emptyList()))
        assertNull(routeGeometryMismatch(placeholder))
    }

    @Test
    fun `GCJ02 geometry, a mismatched plan CRS or a foreign leg provider are refused`() {
        assertNotNull(routeGeometryMismatch(plan(MapProvider.AMAP, CoordinateSystem.GCJ02, leg(MapProvider.AMAP, CoordinateSystem.GCJ02))))
        assertNotNull(routeGeometryMismatch(plan(MapProvider.AMAP, CoordinateSystem.GCJ02, leg(MapProvider.AMAP, CoordinateSystem.WGS84))))
        assertNotNull(routeGeometryMismatch(plan(MapProvider.GOOGLE, CoordinateSystem.WGS84, leg(MapProvider.AMAP, CoordinateSystem.WGS84))))
    }

    private fun leg(provider: MapProvider, crs: CoordinateSystem, geometry: List<GeoPoint> = listOf(from, to)) = TourLeg(
        from = from,
        to = to,
        mode = TravelMode.WALK,
        geometry = geometry,
        steps = emptyList(),
        distanceMeters = 1.0,
        durationSeconds = 1.0,
        source = provider.name,
        provider = provider,
        coordinateSystem = crs,
    )

    private fun plan(provider: MapProvider, crs: CoordinateSystem, leg: TourLeg) = TourPlan(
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
        coordinateSystem = crs,
        regionDataVersion = "test",
    )
}
