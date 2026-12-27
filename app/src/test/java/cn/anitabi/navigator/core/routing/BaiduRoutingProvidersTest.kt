package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.backend.BackendApi
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BaiduRoutingProvidersTest {
    private lateinit var server: MockWebServer
    private lateinit var api: BackendApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = BackendApi(
            httpClient = ApiHttpClient(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org")),
            tokenProvider = IdTokenProvider { "test-token" },
            baseUrl = server.url("/").toString(),
            appVersion = "test",
            regionDataVersion = { REGION_VERSION },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `Baidu source and attribution name the map and stay separate from other services`() {
        assertEquals(BAIDU_SOURCE, MapProvider.BAIDU.routeSource())
        assertEquals(listOf(BAIDU_SOURCE, "百度地图"), MapProvider.BAIDU.routeAttribution())
    }

    @Test
    fun `Baidu transit parses mainland line names fills requested endpoints and keeps real geometry`() = runBlocking {
        val from = GeoPoint(30.0, 120.0)
        val to = GeoPoint(30.01, 120.01)
        val firstWay = listOf(GeoPoint(30.001, 120.001), GeoPoint(30.002, 120.002))
        val rideWay = listOf(GeoPoint(30.002, 120.002), GeoPoint(30.008, 120.008))
        val lastWay = listOf(GeoPoint(30.008, 120.008), GeoPoint(30.009, 120.009))
        val steps = listOf(
            """{"travelMode":"WALK","distanceMeters":100,"durationSeconds":60,"encodedPolyline":"${firstWay.encoded()}"}""",
            """{"travelMode":"TRANSIT","distanceMeters":6000,"durationSeconds":900,"encodedPolyline":"${rideWay.encoded()}", "transit":{"lineName":"地铁1号线(富锦路-莘庄)","vehicleType":"SUBWAY","departureStop":"甲站","arrivalStop":"乙站"}}""",
            """{"travelMode":"WALK","distanceMeters":80,"durationSeconds":0,"encodedPolyline":"${lastWay.encoded()}"}""",
        )
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":6180,"durationSeconds":960,"legs":[{"distanceMeters":6180,"durationSeconds":960,"steps":[${steps.joinToString(",")}]}],""" +
                    """"provider":"BAIDU","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}""",
            ),
        )

        val journey = BackendTransitJourneyProvider(api).journey(
            from = from,
            to = to,
            query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
            context = RoutingProviderContext.AMAP,
        )

        assertEquals("1", server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))
        assertEquals(3, journey.legs.size)
        val (first, ride, last) = journey.legs
        assertTrue(journey.legs.all { it.provider == MapProvider.BAIDU && it.source == BAIDU_SOURCE })
        assertTrue(journey.legs.all { it.coordinateSystem == CoordinateSystem.WGS84 })
        assertEquals(from, first.from)
        assertEquals(firstWay, first.geometry)
        assertNotEquals(first.from, first.geometry.first())
        assertEquals(rideWay, ride.geometry)
        assertEquals(lastWay, last.geometry)
        assertEquals(to, last.to)
        assertNotEquals(last.to, last.geometry.last())
        assertEquals(64.0, last.durationSeconds, 0.001)
        val transit = requireNotNull(ride.transit)
        assertEquals("地铁1号线", transit.line)
        assertEquals("莘庄", transit.direction)
        assertEquals("SUBWAY", transit.vehicleMode)
        assertEquals("地铁1号线 · 开往 莘庄", ride.steps.single().instruction)
    }

    @Test
    fun `Baidu transit accepts real polylines for a ride and a nontrivial walk`() = runBlocking {
        val from = GeoPoint(30.0, 120.0)
        val to = GeoPoint(30.01, 120.01)
        val walkWay = listOf(GeoPoint(30.001, 120.001), GeoPoint(30.002, 120.002))
        val rideWay = listOf(GeoPoint(30.002, 120.002), GeoPoint(30.008, 120.008))
        val steps = listOf(
            baiduStep("WALK", "100", "60", walkWay.encoded()),
            baiduStep("TRANSIT", "6000", "900", rideWay.encoded(), transit = true),
        )
        server.enqueue(MockResponse().setBody(transitBody(steps, rideWay.encoded())))

        val journey = BackendTransitJourneyProvider(api).journey(
            from = from,
            to = to,
            query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
            context = RoutingProviderContext.AMAP,
        )

        assertEquals(listOf(TravelMode.WALK, TravelMode.TRANSIT), journey.legs.map { it.mode })
        assertEquals(walkWay, journey.legs.first().geometry)
        assertEquals(rideWay, journey.legs.last().geometry)
        assertTrue(journey.legs.all { it.provider == MapProvider.BAIDU && it.source == BAIDU_SOURCE })
    }

    @Test
    fun `Baidu transit rejects missing unusable or single-point step geometry even with a real outer polyline`() {
        val validShape = listOf(GeoPoint(30.002, 120.002), GeoPoint(30.006, 120.006)).encoded()
        val singlePoint = PolylineEncoder.encode(listOf(GeoPoint(30.0, 120.0))).replace("\\", "\\\\")
        val validWalk = baiduStep("WALK", "100", "60", validShape)
        val validRide = baiduStep("TRANSIT", "1000", "600", validShape, transit = true)
        val cases = listOf(
            "TRANSIT without geometry" to listOf(validWalk, baiduStep("TRANSIT", "1000", "600", transit = true)),
            "TRANSIT with blank geometry" to listOf(validWalk, baiduStep("TRANSIT", "1000", "600", "", transit = true)),
            "TRANSIT with malformed geometry" to listOf(validWalk, baiduStep("TRANSIT", "1000", "600", "_", transit = true)),
            "TRANSIT with one point" to listOf(validWalk, baiduStep("TRANSIT", "1000", "600", singlePoint, transit = true)),
            "zero-valued TRANSIT without geometry" to listOf(validWalk, baiduStep("TRANSIT", "0", "0", transit = true)),
            "non-trivial WALK without geometry" to listOf(validRide, baiduStep("WALK", "100", "60")),
            "distance-only WALK without geometry" to listOf(validRide, baiduStep("WALK", "100", "0")),
            "time-only WALK without geometry" to listOf(validRide, baiduStep("WALK", "0", "60")),
            "WALK with malformed geometry" to listOf(validRide, baiduStep("WALK", "100", "0", "_")),
            "WALK with one point" to listOf(validRide, baiduStep("WALK", "0", "60", singlePoint)),
        )

        for ((name, steps) in cases) {
            server.enqueue(MockResponse().setBody(transitBody(steps, validShape)))
            assertThrows(name, ApiException.InvalidResponse::class.java) {
                runBlocking {
                    BackendTransitJourneyProvider(api).journey(
                        from = GeoPoint(30.0, 120.0),
                        to = GeoPoint(30.01, 120.01),
                        query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
                        context = RoutingProviderContext.AMAP,
                    )
                }
            }
            assertEquals(name, "1", server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))
        }
    }

    @Test
    fun `Baidu transit keeps a zero-length walk without geometry empty rather than inventing a line`() = runBlocking {
        val shape = listOf(GeoPoint(30.002, 120.002), GeoPoint(30.008, 120.008)).encoded()
        val ride = baiduStep("TRANSIT", "1000", "600", shape, transit = true)
        val emptyWalk = baiduStep("WALK", "0", "0")
        server.enqueue(MockResponse().setBody(transitBody(listOf(ride, emptyWalk), shape)))

        val journey = BackendTransitJourneyProvider(api).journey(
            from = GeoPoint(30.0, 120.0),
            to = GeoPoint(30.1, 120.1),
            query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
            context = RoutingProviderContext.AMAP,
        )

        assertEquals(listOf(TravelMode.TRANSIT, TravelMode.WALK), journey.legs.map { it.mode })
        assertTrue(journey.legs.last().geometry.isEmpty())
    }

    @Test
    fun `Baidu road never replaces missing nontrivial geometry with a straight line`() {
        val shape = listOf(GeoPoint(30.002, 120.002), GeoPoint(30.008, 120.008)).encoded()
        for (mode in listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE)) {
            server.enqueue(
                MockResponse().setBody(
                    """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[]}],""" +
                        """"provider":"BAIDU","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}""",
                ),
            )
            assertThrows("$mode without geometry", ApiException.InvalidResponse::class.java) {
                runBlocking {
                    BackendRoadRoutingProvider(api).directions(
                        mode = mode,
                        points = listOf(GeoPoint(30.0, 120.0), GeoPoint(30.01, 120.01)),
                        context = RoutingProviderContext.AMAP,
                    )
                }
            }
            assertEquals("1", server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))
        }
    }

    @Test
    fun `Baidu road keeps its source geometry and normalized turn instruction`() = runBlocking {
        val from = GeoPoint(30.0, 120.0)
        val to = GeoPoint(30.01, 120.01)
        val way = listOf(GeoPoint(30.001, 120.001), GeoPoint(30.005, 120.005), GeoPoint(30.009, 120.009))
        val shape = way.encoded()
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":1500,"durationSeconds":600,"encodedPolyline":"$shape","legs":[{"distanceMeters":1500,"durationSeconds":600,"encodedPolyline":"$shape","steps":[""" +
                    """{"travelMode":"DRIVE","distanceMeters":1500,"durationSeconds":600,"encodedPolyline":"$shape","instruction":"右转进入人民路","maneuver":"LEFT"}]}],""" +
                    """"provider":"BAIDU","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}""",
            ),
        )

        val route = BackendRoadRoutingProvider(api).directions(
            mode = TravelMode.DRIVE,
            points = listOf(from, to),
            context = RoutingProviderContext.AMAP,
        )

        assertEquals("1", server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))
        val segment = route.segments.single()
        assertEquals(MapProvider.BAIDU, segment.provider)
        assertEquals(way, segment.geometry)
        val step = segment.steps.single()
        assertEquals("右转进入人民路", step.instruction)
        assertEquals("the normalized maneuver names the left turn, not the road name", TurnKind.LEFT, step.turn)
    }

    private fun baiduStep(
        mode: String,
        distanceMeters: String,
        durationSeconds: String,
        shape: String? = null,
        transit: Boolean = false,
    ): String {
        val geometry = shape?.let { ",\"encodedPolyline\":\"$it\"" }.orEmpty()
        val details = if (transit) ",\"transit\":{\"lineShortName\":\"T\",\"vehicleType\":\"BUS\"}" else ""
        return "{\"travelMode\":\"$mode\",\"distanceMeters\":$distanceMeters,\"durationSeconds\":$durationSeconds$geometry$details}"
    }

    private fun transitBody(steps: List<String>, outerShape: String): String =
        """{"distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"$outerShape",""" +
            """ "legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[${steps.joinToString(",")}]}],""" +
            """"provider":"BAIDU","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}"""

    private fun List<GeoPoint>.encoded(): String = PolylineEncoder.encode(this).replace("\\", "\\\\")

    private companion object {
        const val REGION_VERSION = "TEST_ONLY-v1"
    }
}
