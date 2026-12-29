package cn.anitabi.navigator.core.routing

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
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.acceptsLegProvider
import cn.anitabi.navigator.data.network.ApiException
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiduRouteSourcesTest {
    @Test
    fun `legacy AMap plans accept both mainland sources while new Baidu plans reject AMap`() {
        TravelMode.entries.forEach { mode ->
            assertTrue(plan(MapProvider.AMAP).acceptsLegProvider(leg(MapProvider.BAIDU, mode)))
            assertTrue(plan(MapProvider.AMAP).acceptsLegProvider(leg(MapProvider.AMAP, mode)))
            listOf(MapProvider.GOOGLE, MapProvider.TRANSITOUS).forEach { provider ->
                assertTrue(!plan(MapProvider.AMAP).acceptsLegProvider(leg(provider, mode)))
            }
            assertEquals(mode == TravelMode.TRANSIT || mode == TravelMode.WALK, plan(MapProvider.TRANSITOUS).acceptsLegProvider(leg(MapProvider.GOOGLE, mode)))
            assertTrue(!plan(MapProvider.GOOGLE).acceptsLegProvider(leg(MapProvider.BAIDU, mode)))
            assertTrue(!plan(MapProvider.TRANSITOUS).acceptsLegProvider(leg(MapProvider.BAIDU, mode)))
        }
        assertTrue(plan(MapProvider.BAIDU).acceptsLegProvider(leg(MapProvider.BAIDU, TravelMode.WALK)))
        assertTrue(!plan(MapProvider.BAIDU).acceptsLegProvider(leg(MapProvider.AMAP, TravelMode.WALK)))
    }

    @Test
    fun `new mainland trips are entirely Baidu`() = runBlocking {
        val road = ScriptedRoadProvider(listOf(MapProvider.BAIDU, MapProvider.BAIDU))
        val planner = mainlandPlanner(road)
        val points = (0..2).map { point("p$it", 30.0 + it / 10_000.0) }

        val plan = planner.planRoad(roadRequest(points))

        assertEquals(MapProvider.BAIDU, plan.mapProvider)
        assertEquals(listOf(MapProvider.BAIDU, MapProvider.BAIDU), plan.legs.map(TourLeg::provider))
        assertTrue(plan.legs.all(plan::acceptsLegProvider))
        assertEquals(listOf(BAIDU_SOURCE, "百度地图"), plan.attribution)
        assertTrue(road.matrixContexts.isEmpty())
        assertTrue(road.directionContexts.isNotEmpty() && road.directionContexts.all { it == RoutingProviderContext.BAIDU })
    }

    @Test
    fun `rebuilding an old mainland trip uses the SDK and reuses an unchanged Baidu leg`() = runBlocking {
        val road = ScriptedRoadProvider(
            listOf(MapProvider.BAIDU, MapProvider.BAIDU, MapProvider.BAIDU, MapProvider.BAIDU),
            listOf(MapProvider.BAIDU, MapProvider.BAIDU, MapProvider.BAIDU),
        )
        val planner = mainlandPlanner(road)
        val points = (0..4).map { point("p$it", 30.0 + it / 100.0) }
        val plan = planner.planRoad(roadRequest(points))
        val reordered = listOf(points[0], points[2], points[1], points[3], points[4])
        road.directionContexts.clear()

        val rebuilt = planner.rebuild(plan.copy(mapProvider = MapProvider.AMAP), reordered)

        assertEquals(MapProvider.BAIDU, rebuilt.mapProvider)
        assertEquals(
            listOf(MapProvider.BAIDU, MapProvider.BAIDU, MapProvider.BAIDU, MapProvider.BAIDU),
            rebuilt.legs.map(TourLeg::provider),
        )
        assertTrue(rebuilt.legs.all(rebuilt::acceptsLegProvider))
        assertSame("an unchanged Baidu leg stays in place", plan.legs[3], rebuilt.legs[3])
        assertEquals(1, road.directionContexts.size)
        assertEquals(RoutingProviderContext.BAIDU, road.directionContexts.single())
        assertEquals(listOf(BAIDU_SOURCE, "百度地图"), rebuilt.attribution)
    }

    @Test
    fun `Baidu road planning rejects other providers`() {
        val road = ScriptedRoadProvider(listOf(MapProvider.GOOGLE))
        val points = (0..1).map { point("p$it", 30.0 + it / 100.0) }

        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking { mainlandPlanner(road).planRoad(roadRequest(points)) }
        }
        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking { mainlandPlanner(ScriptedRoadProvider(listOf(MapProvider.AMAP))).planRoad(roadRequest(points)) }
        }
    }

    @Test
    fun `legacy transit replanning and ride refresh select Baidu`() = runBlocking {
        val transit = ScriptedTransitProvider(MapProvider.BAIDU, MapProvider.BAIDU, MapProvider.BAIDU)
        val planner = mainlandPlanner(ScriptedRoadProvider(), transit)
        val start = point("a", 30.0)
        val destination = point("b", 30.1)
        val plan = planner.planTransit(
            TransitPlanRequest(
                anime = Anime(1, "Test"),
                selectedPoints = listOf(destination),
                start = start.coordinate,
                endPolicy = EndPolicy.OPEN,
                timeMode = TransitTimeMode.DEPART_AT,
                anchorTime = "2026-08-10T09:00:00+08:00",
            ),
        )
        assertEquals(MapProvider.BAIDU, plan.mapProvider)
        assertEquals(listOf(BAIDU_SOURCE, "百度地图"), plan.attribution)

        val replanned = planner.replanRemaining(
            plan = plan.copy(mapProvider = MapProvider.AMAP),
            currentLocation = start.coordinate,
            completedPointIds = emptySet(),
            currentTime = "2026-08-10T09:05:00+08:00",
            keepOrder = true,
        )

        assertEquals(MapProvider.BAIDU, replanned.mapProvider)
        assertTrue(replanned.legs.all { it.provider == MapProvider.BAIDU })
        assertTrue(replanned.legs.all(replanned::acceptsLegProvider))
        assertEquals(listOf(BAIDU_SOURCE, "百度地图"), replanned.attribution)

        val refreshed = planner.wayAsItRuns(
            plan = replanned,
            legIndex = 0,
            plannedDepartureMillis = Instant.parse("2026-08-10T01:00:00Z").toEpochMilli(),
        )

        assertTrue(refreshed.all { it.provider == MapProvider.BAIDU })
        assertTrue(refreshed.all(replanned::acceptsLegProvider))
        assertEquals(listOf(RoutingProviderContext.BAIDU, RoutingProviderContext.BAIDU, RoutingProviderContext.BAIDU), transit.contexts)
    }

    private fun mainlandPlanner(
        road: RoadRoutingProvider,
        transit: TransitJourneyProvider = ScriptedTransitProvider(),
    ) = TourPlanner(
        roadProvider = road,
        transitProvider = transit,
        classifyTerritory = { TerritoryRegion.MAINLAND_CHINA },
    )

    private fun roadRequest(points: List<PilgrimagePoint>) = RoadPlanRequest(
        anime = Anime(1, "Test"),
        selectedPoints = points,
        start = points.first().coordinate,
        startPointId = points.first().id,
        mode = TravelMode.DRIVE,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        manualOrderPointIds = points.map(PilgrimagePoint::id),
    )

    private fun point(id: String, latitude: Double) = PilgrimagePoint(id, id, GeoPoint(latitude, 120.0))

    private fun plan(provider: MapProvider) = TourPlan(
        id = "test-plan",
        anime = Anime(1, "Test"),
        selectedPoints = emptyList(),
        orderedPoints = emptyList(),
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
        mapProvider = provider,
    )

    private fun leg(provider: MapProvider, mode: TravelMode) = TourLeg(
        from = GeoPoint(30.0, 120.0),
        to = GeoPoint(30.1, 120.1),
        mode = mode,
        geometry = listOf(GeoPoint(30.0, 120.0), GeoPoint(30.1, 120.1)),
        steps = emptyList(),
        distanceMeters = 100.0,
        durationSeconds = 60.0,
        source = provider.routeSource(),
        provider = provider,
    )
}

private class ScriptedRoadProvider(vararg replies: List<MapProvider>) : ProviderAwareRoadRoutingProvider {
    private val remaining = replies.map { it.toMutableList() }.toMutableList()
    val matrixContexts = mutableListOf<RoutingProviderContext>()
    val directionContexts = mutableListOf<RoutingProviderContext>()

    override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix =
        error("Provider context is required")

    override suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
        context: RoutingProviderContext,
    ): TravelMatrix {
        matrixContexts += context
        val values = List(points.size) { from -> List<Double?>(points.size) { to -> if (from == to) 0.0 else 100.0 } }
        return TravelMatrix(values, values)
    }

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute =
        error("Provider context is required")

    override suspend fun directions(
        mode: TravelMode,
        points: List<GeoPoint>,
        context: RoutingProviderContext,
    ): RoadRoute {
        directionContexts += context
        val providers = remaining.removeAt(0)
        return RoadRoute(
            points.zipWithNext().mapIndexed { index, (from, to) ->
                RoadRouteSegment(
                    geometry = listOf(from, to),
                    steps = emptyList(),
                    distanceMeters = 100.0,
                    durationSeconds = 60.0,
                    provider = providers[index % providers.size],
                    coordinateSystem = context.responseCoordinateSystem,
                )
            },
        )
    }
}

private class ScriptedTransitProvider(vararg replies: MapProvider) : ProviderAwareTransitJourneyProvider {
    private val remaining = replies.toMutableList()
    val contexts = mutableListOf<RoutingProviderContext>()

    override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney =
        error("Provider context is required")

    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        context: RoutingProviderContext,
    ): TransitJourney {
        contexts += context
        val provider = remaining.removeAt(0)
        val departure = query.departureTime
            ?: OffsetDateTime.parse(requireNotNull(query.arrivalTime)).minusMinutes(10).toString()
        val arrival = query.arrivalTime
            ?: OffsetDateTime.parse(requireNotNull(query.departureTime)).plusMinutes(10).toString()
        return TransitJourney(
            legs = listOf(
                TourLeg(
                    from = from,
                    to = to,
                    mode = TravelMode.TRANSIT,
                    geometry = listOf(from, to),
                    steps = emptyList(),
                    distanceMeters = 3_000.0,
                    durationSeconds = 600.0,
                    source = provider.routeSource(),
                    provider = provider,
                    coordinateSystem = CoordinateSystem.WGS84,
                ),
            ),
            departureTime = departure,
            arrivalTime = arrival,
        )
    }
}
