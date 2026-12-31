package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.region.JourneyProviderResolutionException
import cn.anitabi.navigator.core.routing.*
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.OffsetDateTime
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class BaiduSdkRoutesTest {
    private val origin = GeoPoint(31.22, 121.45)
    private val places = (1..9).map { n ->
        PilgrimagePoint(n.toString(), "地点$n", GeoPoint(origin.latitude + n * .01, origin.longitude))
    }
    private val anime = Anime(1, "测试")
    private val seen = mutableListOf<BaiduQuery>()
    private val agree = BaiduRouteConsent(true, { true }, {})
    private var source = RouteSource.OFFICIAL
    private val anchor = "2026-12-29T09:00:00+08:00"

    private fun fixture(
        consent: BaiduRouteConsent = agree,
        configured: Boolean = true,
        region: (GeoPoint) -> TerritoryRegion? = { TerritoryRegion.MAINLAND_CHINA },
        lookup: suspend (BaiduQuery) -> BackendRouteLeg = { answer(it) },
    ): RoutesApi = SelectedRoutesApi(
        source = { source },
        official = { error("Unexpected official request") },
        ownKeys = { error("Unexpected personal key request") },
        ownServer = { error("Unexpected self-hosted request") },
        classify = region,
        classifierDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        domestic = BaiduSdkRoutesApi({ "fixture" }, configured, consent) { query ->
            seen += query
            lookup(query)
        },
    )

    private fun planner(api: RoutesApi) = TourPlanner(
        BackendRoadRoutingProvider(api), BackendTransitJourneyProvider(api),
        classifyTerritory = { TerritoryRegion.MAINLAND_CHINA }, regionDataVersion = { "fixture" },
    )

    private fun answer(query: BaiduQuery, metres: Int = 1300, seconds: Int = 600): BackendRouteLeg {
        val ride = if (query.mode == TravelMode.TRANSIT) BackendTransitDetails(
            departureStop = "甲", arrivalStop = "丙", vehicleType = "SUBWAY", lineName = "地铁1号线",
            stopCount = 2, stops = listOf(BackendTransitStop("乙")),
        ) else null
        val path = listOf(query.from, GeoPoint(query.from.latitude, query.from.longitude + .001), query.to)
        return sdkLeg(metres, seconds, listOf(BaiduPart(query.mode, metres, seconds, path, "向前", ride)))
    }

    private fun road(stops: Int, mode: TravelMode = TravelMode.WALK) =
        RoadPlanRequest(anime, places.take(stops), origin, mode = mode, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN)

    private suspend fun RoutesApi.ask(points: List<GeoPoint> = listOf(origin, places[0].coordinate), provider: MapProvider = MapProvider.BAIDU) =
        route(TravelMode.WALK, points, expectedProvider = provider, expectedCoordinateSystem = CoordinateSystem.WGS84)

    @Test fun timeoutReleasesTheQueueAndAllowsTheNextRequest() = runTest {
        val api = fixture { query ->
            if (seen.size == 1) awaitCancellation()
            answer(query)
        }
        val failure = runCatching { api.ask() }.exceptionOrNull()
        assertEquals(BaiduProblem.TIMEOUT, (failure as ApiException.BaiduUnavailable).reason)
        assertEquals(MapProvider.BAIDU, api.ask().provider)
    }

    @Test fun allThreeSettingsAndAllFourModesUseOnlyTheSdk() = runTest {
        val planner = planner(fixture())
        for (setting in RouteSource.entries) {
            source = setting
            for (mode in TravelMode.entries) {
                val plan = if (mode != TravelMode.TRANSIT) planner.planRoad(road(1, mode)) else planner.planTransit(
                    TransitPlanRequest(anime, places.take(1), origin, endPolicy = EndPolicy.OPEN,
                        timeMode = TransitTimeMode.NOW, anchorTime = anchor, routingPreference = TransitRoutingPreference.LESS_WALKING),
                )
                assertEquals(MapProvider.BAIDU, plan.mapProvider)
                val leg = plan.legs.single()
                assertEquals(MapProvider.BAIDU, leg.provider)
                assertEquals(3, leg.geometry.size)
                assertEquals(mode, seen.last().mode)
                if (mode == TravelMode.TRANSIT) {
                    assertEquals(TransitRoutingPreference.LESS_WALKING, seen.last().preference)
                    assertEquals("乙", leg.transit?.intermediateStops?.single()?.name)
                    assertNull(leg.transit?.departureTime)
                }
            }
        }
        assertEquals(12, seen.size)
    }

    @Test fun mixedUnknownAndWrongSourceInputsCannotSendTheStops() = runTest {
        val mixed = fixture(region = { if (it == origin) TerritoryRegion.MAINLAND_CHINA else TerritoryRegion.JAPAN })
        assertTrue(runCatching { mixed.ask() }.exceptionOrNull() is JourneyProviderResolutionException.MixedMapProviders)
        assertTrue(runCatching { fixture(region = { null }).ask() }.exceptionOrNull() is JourneyProviderResolutionException.RegionUnresolved)
        assertTrue(runCatching { fixture().ask(provider = MapProvider.GOOGLE) }.exceptionOrNull() is ApiException.MixedMapProviders)
        assertTrue(runCatching { fixture(configured = false).ask() }.exceptionOrNull() is ApiException.BaiduUnavailable)
        assertTrue(seen.isEmpty())
        val special = fixture(region = { TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY })
        assertEquals(MapProvider.BAIDU, special.ask(provider = MapProvider.AMAP).provider)
    }

    @Test fun pendingOptInAndWithdrawalBlockLateAnswers() = runTest {
        var withdrawn = false
        val consent = BaiduRouteConsent(null, { true }, { withdrawn = true })
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val api = fixture(consent) {
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        assertTrue(runCatching { api.ask() }.exceptionOrNull() is ApiException.BaiduUnavailable)
        consent.canAsk = true
        val response = async { runCatching { api.ask() } }
        val pending = consent.pending.filterNotNull().first()
        assertTrue(seen.isEmpty())
        pending.complete(true)
        started.await()
        consent.change(false)
        assertTrue(response.await().exceptionOrNull() is ApiException.BaiduUnavailable)
        assertTrue(cancelled.isCompleted && withdrawn)
        assertTrue(runCatching { api.ask() }.exceptionOrNull() is ApiException.BaiduUnavailable)
        assertEquals(1, seen.size)
    }

    @Test fun orderingIsBoundedAndManualOrderIsNeverImproved() = runTest {
        val planner = planner(fixture())
        val auto = planner.planRoad(road(9))
        assertEquals(9, auto.legs.size)
        assertTrue("9 baseline and up to six extra, got ${seen.size}", seen.size in 10..15)
        assertEquals(seen.size, seen.distinct().size)
        seen.clear()
        val order = places.reversed().map { it.id }
        val manual = planner.planRoad(road(9).copy(manualOrderPointIds = order))
        assertEquals(order, manual.orderedPoints.map { it.id })
        assertEquals(9, seen.size)
        seen.clear()
        val fixed = planner.planRoad(road(3).copy(endPolicy = EndPolicy.FIXED, fixedEndPointId = "1"))
        assertEquals("1", fixed.orderedPoints.last().id)
        assertEquals("1", fixed.legs.last().destinationPointId)
    }

    @Test fun compareEveryChangedDirectionAndIncludeTheJourneyHome() = runTest {
        val a = places.first().coordinate
        val b = places[1].coordinate
        val planner = planner(fixture { q ->
            val time = when (q.from to q.to) {
                origin to a -> 1000
                a to origin -> 3000
                else -> 100
            }
            answer(q, if (q.from == b && q.to == a) 5000 else 1000, time)
        })
        val fast = planner.planRoad(road(2))
        assertEquals(listOf("2", "1"), fast.orderedPoints.map { it.id })
        assertEquals(listOf(b, a), fast.legs.map { it.to })
        assertEquals(200.0, fast.estimatedDurationSeconds, 0.0)
        val short = planner.planRoad(road(2).copy(objective = RouteObjective.SHORTEST))
        assertEquals(listOf("1", "2"), short.orderedPoints.map { it.id })
        val loop = planner.planRoad(road(2).copy(endPolicy = EndPolicy.RETURN_TO_START))
        assertEquals(listOf("1", "2"), loop.orderedPoints.map { it.id })
        assertEquals(origin, loop.legs.last().to)
        assertNull(loop.legs.last().destinationPointId)
    }

    @Test fun retainCompleteBaselineOnTimeoutOrRateLimitAndPropagateCancellation() = runTest {
        for (timeout in listOf(false, true)) {
            seen.clear()
            val api = fixture { q ->
                if (seen.size > 2) {
                    if (timeout) delay(12_000) else throw ApiException.RateLimited()
                }
                answer(q)
            }
            val plan = planner(api).planRoad(road(2))
            assertEquals(listOf("1", "2"), plan.legs.map { it.destinationPointId })
            assertEquals(3, seen.size)
        }
        val started = CompletableDeferred<Unit>()
        val request = async { planner(fixture { started.complete(Unit); awaitCancellation() }).planRoad(road(2)) }
        started.await()
        request.cancelAndJoin()
        assertTrue(request.isCancelled)
    }

    @Test fun transitChecksDwellAndAllDatedConnectionsBeforeChangingOrder() = runBlocking {
        val request = TransitPlanRequest(
            anime, places.take(2), origin, endPolicy = EndPolicy.OPEN, dwellMinutes = 15,
            timeMode = TransitTimeMode.DEPART_AT, anchorTime = anchor,
            routingPreference = TransitRoutingPreference.FEWER_TRANSFERS,
        )
        val a = places.first().coordinate
        val b = places[1].coordinate
        for (scenario in listOf("dated", "missed", "no-timetable", "manual")) {
            seen.clear()
            val plan = planner(fixture { query ->
                val scheduled = OffsetDateTime.parse(query.departureTime)
                val duration = if (query.from == origin && query.to == a) 1800 else 600
                val leaves = if (scenario == "missed" && query.from == b) scheduled.minusMinutes(1) else scheduled
                val leg = answer(query, seconds = duration)
                val step = leg.steps.single()
                if (scenario == "no-timetable") leg else leg.copy(
                    steps = listOf(step.copy(transit = step.transit?.copy(
                        departureTime = leaves.toString(),
                        arrivalTime = leaves.plusSeconds(duration.toLong()).toString(),
                    ))),
                )
            }).planTransit(if (scenario == "manual") request.copy(manualOrderPointIds = listOf("1", "2")) else request)
            assertTrue(seen.all { it.preference == TransitRoutingPreference.FEWER_TRANSFERS })
            assertEquals(if (scenario == "dated") listOf("2", "1") else listOf("1", "2"), plan.orderedPoints.map { it.id })
            assertEquals(if (scenario == "no-timetable" || scenario == "manual") 2 else 4, seen.size)
            if (scenario == "dated") {
                assertEquals(OffsetDateTime.parse(anchor).plusMinutes(25).toInstant(), OffsetDateTime.parse(seen.last().departureTime).toInstant())
            }
        }
    }

    @Test fun shortWalkingStepsUseTheSdkEntryAndExitWithoutInventingMissingShapes() {
        val end = GeoPoint(origin.latitude + 0.0005, origin.longitude)
        val mid = GeoPoint(origin.latitude + 0.0002, origin.longitude)
        assertEquals(listOf(origin, end), roadShape(listOf(origin), origin, end, 58))
        assertEquals(listOf(origin, end), roadShape(listOf(end), origin, end, 58))
        assertEquals(listOf(origin, mid, end), roadShape(listOf(mid), origin, end, 58))
        assertEquals(listOf(origin), roadShape(listOf(origin), origin, GeoPoint(0.0, 0.0), 58))
        assertTrue(roadShape(emptyList(), origin, end, 58).isEmpty())
        assertEquals(listOf(origin, end), roadShape(listOf(origin, end), end, origin, 58))
    }

    @Test fun snappedStepsAndTheirFirstPointsSurviveTheActualRoadProviderAtE5() = runTest {
        // Deliberately different requested stops, snapped start, corner and end. No inverse round-trip oracle.
        val start = GeoPoint(31.2200048, 121.4500049)
        val corner = GeoPoint(31.2200048, 121.4502051)
        val end = GeoPoint(31.2201948, 121.4502051)
        val response = sdkLeg(40, 32, listOf(
            BaiduPart(TravelMode.WALK, 19, 15, listOf(start, corner), null),
            BaiduPart(TravelMode.WALK, 21, 17, listOf(corner, end), null),
        ))
        val requested = listOf(GeoPoint(31.21991, 121.45), GeoPoint(31.22029, 121.45021))
        val road = BackendRoadRoutingProvider(fixture { response })
            .directions(TravelMode.WALK, requested, RoutingProviderContext.BAIDU)
        val leg = road.toTourLegs(requested, TravelMode.WALK, listOf("own-control")).single()
        val expected = listOf(origin, GeoPoint(31.22, 121.45021), GeoPoint(31.22019, 121.45021))
        assertEquals(requested, listOf(leg.from, leg.to))
        assertEquals(expected, leg.geometry)
        assertEquals(expected.take(2), leg.steps.map { it.coordinate })
        assertEquals("TURN_LEFT", response.steps.first().maneuver)
        assertEquals(1, seen.size)
        val errors = listOf(start, corner, end).zip(leg.geometry, TourOptimizer::haversineMeters)
        assertTrue(errors.all { it in 0.69..0.73 })
        println("SYNTHETIC_E5 vertices=3 steps=2 maxMetres=" + errors.max())
    }

    @Test fun theLegacyLengthCheckAloneCannotProveWhichSideOfAStreetTheNodeIsOn() {
        // Two parallel paths, 10 m apart. One invalid node is still within the length budget.
        val across = GeoPoint(31.22009, 121.45)
        val end = GeoPoint(31.22, 121.45021)
        val original = listOf(origin, end)
        val joined = roadShape(original, across, end, 22)
        assertEquals(listOf(across, origin, end), joined)
        val metres = TourOptimizer.haversineMeters(origin, across)
        assertEquals(10.01, metres, 0.02)
        assertEquals(listOf(origin, across), roadShape(listOf(origin), origin, across, 5))
        assertEquals(original, roadShape(original, across, end, 20))
        assertEquals(original, roadShape(original, null, null, 22))
        println("SYNTHETIC_NODE addedMetres=$metres")
    }

    @Test fun concatenationIntroducesAnEdgeNotPresentInEitherStepAndKeepsRealBacktracks() {
        val b = GeoPoint(31.22, 121.45021)
        val c = GeoPoint(31.22009, 121.45021)
        val d = GeoPoint(31.22009, 121.45042)
        fun walk(vararg path: GeoPoint) = BaiduPart(TravelMode.WALK, 20, 15, path.toList(), null)
        fun decode(value: String?) = PolylineDecoder.decode(requireNotNull(value), precision = 5)
        val gap = sdkLeg(40, 30, listOf(walk(origin, b), walk(c, d)))
        assertEquals(listOf(listOf(origin, b), listOf(c, d)), gap.steps.map { decode(it.encodedPolyline) })
        val line = decode(gap.encodedPolyline)
        assertEquals(listOf(origin, b, c, d), line)
        assertEquals("TURN_RIGHT", gap.steps.first().maneuver)
        val added = line.zipWithNext().sumOf { (a, z) -> TourOptimizer.haversineMeters(a, z) } -
            gap.steps.sumOf { step -> decode(step.encodedPolyline).zipWithNext().sumOf { (a, z) -> TourOptimizer.haversineMeters(a, z) } }
        assertEquals(10.01, added, 0.02)
        val back = sdkLeg(40, 30, listOf(walk(origin, b), walk(b, origin)))
        assertEquals(listOf(origin, b, origin), decode(back.encodedPolyline))
        assertThrows(IllegalArgumentException::class.java) { sdkLeg(20, 15, listOf(walk(origin))) }
        println("SYNTHETIC_JOIN additionalMetres=$added turn=" + gap.steps.first().maneuver)
    }

    @Test fun sameCityStepsUseOneAlternativeButCrossCityStepsKeepEveryConnection() {
        val steps = listOf(listOf("walk"), listOf("bus1", "bus2"), listOf("walk home"))
        assertEquals(listOf("walk", "bus1", "walk home"), transitSteps(steps, true))
        assertEquals(listOf("walk", "bus1", "bus2", "walk home"), transitSteps(steps, false))
        assertEquals(listOf("a", "b"), transitSteps(listOf(listOf("a"), listOf("b")), null))
        assertThrows(IllegalArgumentException::class.java) { transitSteps(steps, null) }
        assertThrows(IllegalArgumentException::class.java) { transitSteps(steps + listOf(emptyList<String>()), true) }
    }

    @Test fun incompleteGeometryStopsAndTimetablesDoNotCreateFalseNavigationData() {
        assertThrows(IllegalArgumentException::class.java) {
            sdkLeg(2, 2, listOf(BaiduPart(TravelMode.WALK, 2, 2, emptyList(), null)))
        }
        val stops = listOf("甲", "乙", "丙").map { BackendTransitStop(it) }
        assertEquals(listOf(stops[1]), intermediateStops("甲", "丙", 2, stops))
        assertTrue(intermediateStops("甲", "丙", 4, stops).isEmpty())
        assertNull(sdkRideTimes("08:00", "08:20", anchor))
        assertNull(sdkRideTimes("2026-12-29 08:55:00", "2026-12-29 09:10:00", anchor))
        assertNotNull(sdkRideTimes("2026-12-29 09:10:00", "2026-12-29 09:25:00", anchor))
        assertTrue(TourOptimizer.haversineMeters(origin, Bd09.toWgs84(Bd09.fromWgs84(origin))) < 2.0)
    }
}
