package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.acceptsLegProvider
import cn.anitabi.navigator.core.region.JapanRegion
import cn.anitabi.navigator.data.network.ApiException
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JapanTransitPlanningIntegrationTest {
    private val anime = Anime(1, "Japan transit test")

    @Test
    fun `all Japanese points plan transit in the app with Transitous`() = runBlocking {
        val road = CountingRoadProvider()
        val transit = CountingTransitProvider()
        val planner = TourPlanner(road, transit, classifyRegion = ::regionByLongitude)
        val selectedPoints = listOf(
            point("tokyo", 35.6762, 139.6503),
            point("sendai", 38.2682, 140.8694),
            point("sapporo", 43.0618, 141.3545),
        )

        val plan = planner.planTransit(
            transitRequest(points = selectedPoints, start = GeoPoint(35.6895, 139.6917)),
        )

        assertEquals(MapProvider.TRANSITOUS, plan.mapProvider)
        assertEquals(MapProvider.TRANSITOUS, planner.transitProvider(selectedPoints))
        assertEquals(0, road.matrixCalls)
        assertEquals(0, road.directionCalls)
        assertEquals(selectedPoints.size, transit.journeyCalls)
        assertEquals(setOf(MapProvider.TRANSITOUS), transit.contexts.map { it.provider }.toSet())
        assertTrue(plan.legs.any { it.mode == TravelMode.TRANSIT })
        assertTrue(plan.legs.all(plan::acceptsLegProvider))
        assertTrue(plan.attribution.contains(TRANSITOUS_ATTRIBUTION))
    }

    @Test
    fun `a Google walk served for a Transitous stretch needs no second request`() = runBlocking {
        val road = CountingRoadProvider()
        val transit = CountingTransitProvider { from, to ->
            if (TourOptimizer.haversineMeters(from, to) < SHORT_WALK_METERS) servedWalk(from, to, MapProvider.GOOGLE) else null
        }
        val planner = TourPlanner(road, transit, classifyRegion = ::regionByLongitude)
        val points = listOf(point("station", 35.6762, 139.6503), point("next", 35.6790, 139.6503))

        val plan = planner.planTransit(transitRequest(points = points, start = GeoPoint(35.6, 139.6917)))

        assertEquals(listOf(TravelMode.TRANSIT, TravelMode.WALK), plan.legs.map(TourLeg::mode))
        assertEquals(listOf(MapProvider.TRANSITOUS, MapProvider.GOOGLE), plan.legs.map(TourLeg::provider))
        assertEquals(listOf("station", "next"), plan.legs.map(TourLeg::destinationPointId))
        assertTrue(plan.legs.all(plan::acceptsLegProvider))
        assertEquals(2, transit.journeyCalls)
        assertEquals(0, road.directionCalls)
    }

    @Test
    fun `rides from Google and from Transitous go together in one trip`() = runBlocking {
        val transit = CountingTransitProvider { from, to ->
            if (TourOptimizer.haversineMeters(from, to) < SHORT_WALK_METERS) googleRide(from, to) else null
        }
        val planner = TourPlanner(CountingRoadProvider(), transit, classifyRegion = ::regionByLongitude)
        val points = listOf(point("station", 35.6762, 139.6503), point("next", 35.6790, 139.6503))

        val plan = planner.planTransit(transitRequest(points = points, start = GeoPoint(35.6, 139.6917)))

        assertEquals(MapProvider.TRANSITOUS, plan.mapProvider)
        assertEquals(listOf(MapProvider.TRANSITOUS, MapProvider.GOOGLE), plan.legs.map(TourLeg::provider))
        assertTrue(plan.legs.all { it.mode == TravelMode.TRANSIT })
        assertTrue(plan.legs.all(plan::acceptsLegProvider))
    }

    @Test
    fun `a ride or a walk from a provider that does not belong to the trip is refused`() {
        val points = listOf(point("station", 35.6762, 139.6503), point("next", 35.6790, 139.6503))
        val answers = listOf<(GeoPoint, GeoPoint) -> TourLeg?>(
            { from, to -> servedWalk(from, to, MapProvider.AMAP).copy(mode = TravelMode.TRANSIT) },
            { from, to -> servedWalk(from, to, MapProvider.AMAP) },
        )
        answers.forEach { answer ->
            val planner = TourPlanner(
                CountingRoadProvider(), CountingTransitProvider(answer), classifyRegion = ::regionByLongitude,
            )
            assertThrows(ApiException.InvalidResponse::class.java) {
                runBlocking { planner.planTransit(transitRequest(points = points, start = GeoPoint(35.6, 139.6917))) }
            }
        }
    }

    private fun googleRide(from: GeoPoint, to: GeoPoint) =
        servedWalk(from, to, MapProvider.GOOGLE).copy(mode = TravelMode.TRANSIT)

    private fun servedWalk(from: GeoPoint, to: GeoPoint, provider: MapProvider) = TourLeg(
        from = from,
        to = to,
        mode = TravelMode.WALK,
        geometry = listOf(from, to),
        steps = emptyList(),
        distanceMeters = 320.0,
        durationSeconds = 600.0,
        source = provider.routeSource(),
        provider = provider,
    )

    @Test
    fun `all non Japanese points keep Google transit`() = runBlocking {
        val road = CountingRoadProvider()
        val transit = CountingTransitProvider()
        val planner = TourPlanner(road, transit, classifyRegion = ::regionByLongitude)
        val selectedPoints = listOf(
            point("seoul", 37.5665, 126.9780),
            point("busan", 35.1796, 129.0756),
        )

        val plan = planner.planTransit(transitRequest(points = selectedPoints))

        assertEquals(MapProvider.GOOGLE, plan.mapProvider)
        assertEquals(0, road.matrixCalls)
        assertEquals(0, road.directionCalls)
        assertEquals(selectedPoints.size, transit.journeyCalls)
        assertEquals(setOf(MapProvider.GOOGLE), transit.contexts.map { it.provider }.toSet())
        assertTrue(plan.legs.all { it.mode == TravelMode.TRANSIT })
    }

    @Test
    fun `Japanese road trips stay with Google`() {
        val planner = TourPlanner(CountingRoadProvider(), CountingTransitProvider(), classifyRegion = ::regionByLongitude)
        val points = listOf(point("tokyo", 35.6762, 139.6503), point("sendai", 38.2682, 140.8694))

        listOf(TravelMode.DRIVE, TravelMode.BIKE, TravelMode.WALK).forEach { mode ->
            assertEquals(MapProvider.GOOGLE, planner.routeProvider(mode, points.first().coordinate, points))
        }
    }

    @Test
    fun `mixed Japanese and non Japanese points fail before either provider`() {
        val road = CountingRoadProvider()
        val transit = CountingTransitProvider()
        val planner = TourPlanner(road, transit, classifyRegion = ::regionByLongitude)
        val japan = point("tokyo", 35.6762, 139.6503)
        val nonJapan = point("seoul", 37.5665, 126.9780)

        listOf(
            listOf(japan, nonJapan),
            listOf(nonJapan, japan),
            listOf(japan, japan.copy(id = "tokyo-2"), nonJapan),
        ).forEach { mixedPoints ->
            assertThrows(MixedTransitRegionException::class.java) {
                runBlocking {
                    planner.planTransit(transitRequest(points = mixedPoints))
                }
            }
        }

        assertEquals(0, road.matrixCalls)
        assertEquals(0, road.directionCalls)
        assertEquals(0, transit.journeyCalls)
    }

    private fun transitRequest(
        points: List<PilgrimagePoint>,
        start: GeoPoint = GeoPoint(37.5, 126.9),
        anchorTime: String = "2026-08-01T09:00:00+09:00",
    ) = TransitPlanRequest(
        anime = anime,
        selectedPoints = points,
        start = start,
        endPolicy = EndPolicy.OPEN,
        timeMode = TransitTimeMode.NOW,
        anchorTime = anchorTime,
    )

    private fun point(id: String, latitude: Double, longitude: Double) = PilgrimagePoint(
        id = id,
        name = id,
        coordinate = GeoPoint(latitude, longitude),
    )

    private fun regionByLongitude(coordinate: GeoPoint): JapanRegion =
        if (coordinate.longitude >= 130.0) JapanRegion.JAPAN else JapanRegion.NON_JAPAN
}

private class CountingRoadProvider : RoadRoutingProvider {
    var matrixCalls = 0
    var directionCalls = 0

    override suspend fun matrix(
        mode: TravelMode,
        points: List<GeoPoint>,
        objective: RouteObjective,
    ): TravelMatrix {
        matrixCalls += 1
        error("Road matrix must not be called")
    }

    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute {
        directionCalls += 1
        error("Road directions must not be called")
    }
}

/** Answers as the provider the planner asked for, so every leg carries that provider. */
private class CountingTransitProvider(
    private val ownAnswer: (GeoPoint, GeoPoint) -> TourLeg? = { _, _ -> null },
) : ProviderAwareTransitJourneyProvider {
    var journeyCalls = 0
    val contexts = mutableListOf<RoutingProviderContext>()

    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
    ): TransitJourney = journey(from, to, query, RoutingProviderContext.GOOGLE)

    override suspend fun journey(
        from: GeoPoint,
        to: GeoPoint,
        query: TransitJourneyQuery,
        context: RoutingProviderContext,
    ): TransitJourney {
        journeyCalls += 1
        contexts += context
        val departure = query.departureTime
            ?: OffsetDateTime.parse(requireNotNull(query.arrivalTime)).minusMinutes(10).toString()
        val arrival = query.arrivalTime
            ?: OffsetDateTime.parse(requireNotNull(query.departureTime)).plusMinutes(10).toString()
        return TransitJourney(
            legs = listOf(
                ownAnswer(from, to) ?: TourLeg(
                    from = from,
                    to = to,
                    mode = TravelMode.TRANSIT,
                    geometry = listOf(from, to),
                    steps = emptyList(),
                    distanceMeters = 100.0,
                    durationSeconds = 600.0,
                    source = context.provider.routeSource(),
                    provider = context.provider,
                ),
            ),
            departureTime = departure,
            arrivalTime = arrival,
        )
    }
}
