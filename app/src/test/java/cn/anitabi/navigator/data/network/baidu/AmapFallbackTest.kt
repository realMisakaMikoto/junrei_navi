package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.routing.*
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.*
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import cn.anitabi.navigator.ui.navigation.routeCredits
import cn.anitabi.navigator.ui.planner.AmapSection
import cn.anitabi.navigator.ui.planner.amapSections
import cn.anitabi.navigator.ui.planner.groupTransitJourneySections
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AmapFallbackTest {
    private val gate = GeoPoint(31.209593, 121.463760)
    private val frame = GeoPoint(31.209593, 121.463761)
    private val next = GeoPoint(31.209584, 121.463733)
    private val hotel = GeoPoint(31.193604, 121.467919)
    private val start = "2026-12-29T09:00:00+08:00"

    private fun routes(
        server: RoutesApi,
        limit: MapLimit = MapLimit(20, 100),
        transport: MapTransport,
    ) = OfficialRoutesApi(
        server, transport, BaiduVerification(), { "regions" }, { TerritoryRegion.MAINLAND_CHINA },
        official = { true }, enabled = { true }, limit = limit,
    )

    private fun planner(api: RoutesApi) = TourPlanner(
        BackendRoadRoutingProvider(api), BackendTransitJourneyProvider(api),
        classifyTerritory = { TerritoryRegion.MAINLAND_CHINA }, regionDataVersion = { "regions" },
    )

    private fun request(vararg stops: GeoPoint) = TransitPlanRequest(
        Anime(1, "Test"), stops.mapIndexed { i, point -> PilgrimagePoint("p$i", "田子坊", point) },
        start = gate, endPolicy = EndPolicy.OPEN, manualOrderPointIds = stops.indices.map { "p$it" },
        timeMode = TransitTimeMode.DEPART_AT, anchorTime = start, dwellMinutes = 15,
    )

    @Test fun twoCameraPositionsAtOneBaiduCoordinateKeepBothVisitsAndStaysWithoutARequest() = runBlocking {
        assertNotEquals(gate, frame)
        assertTrue(sameBaiduStop(gate, frame))
        assertFalse(sameBaiduStop(gate, next))
        val api = routes(TestRoutes { error("no fallback") }) { error("no web lookup") }
        val progress = mutableListOf<Int>()
        val plan = planner(api).planTransit(request(gate, frame)) { done, _ -> progress += done }
        assertEquals(listOf(1, 2), progress)
        assertEquals(listOf("p0", "p1"), plan.legs.map { it.destinationPointId })
        assertEquals(listOf(gate, frame), plan.legs.map { it.to })
        assertEquals(1800.0, plan.estimatedDurationSeconds, 0.0)
        assertTrue(plan.legs.all { it.isStationary && it.amapReason == null })
        assertTrue(plan.attribution.isEmpty())
        assertTrue(routeCredits(plan).isEmpty())
    }

    @Test fun aDifferentPointMetresAwayStillAsksBaiduAndTheTwoStopsDoNotForceARoadBatchSwitch() = runBlocking {
        var requests = 0
        val api = routes(TestRoutes { error("no fallback") }) {
            requests++
            baiduFixture("walk")
        }
        val route = BackendRoadRoutingProvider(api).directions(TravelMode.WALK, listOf(gate, frame, next), RoutingProviderContext.AMAP)
        assertEquals(1, requests)
        assertEquals(2, route.segments.size)
        assertEquals(0.0, route.segments.first().distanceMeters, 0.0)
        assertTrue(route.segments.last().distanceMeters > 0)
        assertTrue(route.segments.all { it.provider == MapProvider.BAIDU && it.amapReason == null })
    }

    @Test fun onlyTheFailedJourneyGetsAReasonEvenWithMultipleRidesAndReturningBaiduResults() = runBlocking {
        val fallback = TestRoutes {
            val encoded = PolylineEncoder.encode(listOf(hotel, gate))
            val ride = BackendRouteStep("TRANSIT", 1000.0, 180.0, encoded, transit = BackendTransitDetails(vehicleType = "BUS"))
            response(BackendRouteLeg(2000.0, 360.0, steps = listOf(ride, ride)))
        }
        var queries = 0
        val api = routes(fallback) { url ->
            when (url.queryParameter("qt")) {
                "bt" -> if (++queries == 2) throw MapFailure(MapFailure.Kind.UNAVAILABLE, detail = MapFailure.Detail.TIMEOUT)
                    else baiduFixture("transit")
                "bsl" -> baiduFixture("bsl-line1")
                else -> error("unexpected request")
            }
        }
        val plan = planner(api).planTransit(request(hotel, gate, hotel))
        assertEquals(1, fallback.requests.size)
        val sections = groupTransitJourneySections(plan.legs)
        assertEquals(listOf(MapProvider.BAIDU, MapProvider.AMAP, MapProvider.BAIDU), sections.map { it.legs.first().provider })
        assertEquals(2, sections[1].legs.size)
        assertEquals(listOf(AmapSection("1 田子坊 → 2 田子坊", AmapReason.TIMEOUT)), plan.amapSections(sections, 1, "当前位置"))
    }

    @Test fun aWalkChosenAfterNoBusReportsTheActualWalkingFailure() = runBlocking {
        var calls = 0
        val server = TestRoutes {
            if (++calls == 1) throw ApiException.NoRoute()
            response(BackendRouteLeg(12.0, 10.0))
        }
        val api = routes(server) { url ->
            if (url.queryParameter("qt") == "bt") throw MapFailure(MapFailure.Kind.NO_ROUTE)
            throw MapFailure(MapFailure.Kind.UNAVAILABLE, detail = MapFailure.Detail.CONNECTION)
        }
        val plan = planner(api).planTransit(request(next))
        assertTrue(plan.isWalkedTransit)
        assertEquals(2, calls)
        assertEquals(AmapReason.CONNECTION, plan.legs.single().amapReason)
        assertEquals(listOf(AmapSection("当前位置 → 1 田子坊", AmapReason.CONNECTION)),
            plan.amapSections(groupTransitJourneySections(plan.legs), 1, "当前位置"))
    }

    @Test fun refusalCooldownAndDailyLimitRemainDistinct() = runBlocking {
        val server = TestRoutes { response(BackendRouteLeg(100.0, 80.0)) }
        val paused = routes(server) { throw MapFailure(MapFailure.Kind.REFUSED) }
        val exhausted = routes(server, MapLimit(10, 0)) { error("must not query") }
        suspend fun reason(api: RoutesApi) = BackendRoadRoutingProvider(api)
            .directions(TravelMode.WALK, listOf(gate, next), RoutingProviderContext.AMAP).segments.single().amapReason
        assertEquals(AmapReason.REFUSED, reason(paused))
        assertEquals(AmapReason.COOLDOWN, reason(paused))
        assertEquals(AmapReason.DAILY_LIMIT, reason(exhausted))
    }

    private fun response(leg: BackendRouteLeg) = BackendRouteResponse(
        leg.distanceMeters, leg.durationSeconds, legs = listOf(leg), provider = MapProvider.AMAP,
        coordinateSystem = CoordinateSystem.WGS84, regionDataVersion = "regions",
    )
}
