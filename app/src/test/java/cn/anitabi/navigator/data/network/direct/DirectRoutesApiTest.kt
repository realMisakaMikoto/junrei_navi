package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.BackendTransitJourneyProvider
import cn.anitabi.navigator.core.routing.TransitJourneyQuery
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendApi
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.security.KeyService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DirectRoutesApiTest {
    @get:Rule internal val provider = FakeProvider()

    /** What each kind of question is answered with; the order they were asked in is in [asked]. */
    private var ride: MockResponse = amapRide()
    private var walk: MockResponse = googleWalk(600)

    private val asked get() = provider.requests.map { request ->
        val path = request.requestUrl?.encodedPath.orEmpty()
        when {
            path.startsWith("/directions") && request.body.clone().readUtf8().contains("\"TRANSIT\"") -> "google ride"
            path.startsWith("/directions") -> "google walk"
            path.startsWith("/distanceMatrix") -> "google matrix"
            path.endsWith("/plan") -> "transitous ride"
            path.endsWith("/integrated") -> "amap ride"
            path.endsWith("/walking") -> "amap walk"
            else -> path
        }
    }.filterNot { it.startsWith("/") }

    @Test
    fun `a user's own keys never send the Baidu header or accept a Baidu provider`() {
        walk = amapWalk(600)
        assertEquals(MapProvider.AMAP, transit(MapProvider.AMAP, MapProvider.AMAP, 390).provider)
        assertTrue(provider.requests.isNotEmpty())
        assertTrue(provider.requests.none { it.getHeader(BackendApi.BAIDU_HEADER) != null })

        provider.requests.clear()
        assertThrows(ApiException.InvalidArgument::class.java) { transit(MapProvider.BAIDU, null, 5_000) }
        assertThrows(ApiException.InvalidArgument::class.java) {
            runBlocking {
                api().matrix(
                    mode = TravelMode.WALK,
                    coordinates = listOf(ORIGIN, GeoPoint(ORIGIN.latitude + 0.01, ORIGIN.longitude)),
                    objective = RouteObjective.FASTEST,
                    expectedProvider = MapProvider.BAIDU,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
        assertTrue("Baidu is never called with a user's own keys", provider.requests.isEmpty())
    }

    private fun api(keys: FakeKeys = FakeKeys.all(), regions: String? = "TEST_ONLY-v1"): DirectRoutesApi {
        provider.answer = { request ->
            val path = request.requestUrl?.encodedPath.orEmpty()
            when {
                path.endsWith("/convert") -> amapConversion(request)
                path.endsWith("/regeo") -> amap(""""regeocode":{"addressComponent":{"citycode":"010"}}""")
                path.endsWith("/integrated") || path.endsWith("/plan") -> ride
                request.body.clone().readUtf8().contains("\"TRANSIT\"") -> ride
                else -> walk
            }
        }
        val usage = ProviderUsageMeter(MemoryUsageStore()) { TEST_NOW }
        return DirectRoutesApi(
            google = GoogleRoutesClient(provider.http, keys, usage, GoogleOptions(baseUrl = provider.url)),
            amap = AmapClient(provider.http, keys, AmapOptions(baseUrl = provider.url, startsPerSecond = 1_000)),
            transitous = TransitousClient(
                provider.http, usage,
                TransitousOptions(planUrl = provider.url.newBuilder().addPathSegments("api/v6/plan").build(), now = { TEST_NOW }),
            ),
            regionDataVersion = { regions },
        )
    }

    private fun transit(
        rideProvider: MapProvider,
        walkProvider: MapProvider?,
        straightMeters: Int,
        api: DirectRoutesApi = api(),
        arrivalTime: String? = null,
        modes: Set<TransitTravelMode> = emptySet(),
    ): BackendRouteResponse = runBlocking {
        api.route(
            mode = TravelMode.TRANSIT,
            locations = listOf(ORIGIN, GeoPoint(ORIGIN.latitude + straightMeters / METERS_PER_DEGREE, ORIGIN.longitude)),
            arrivalTime = arrivalTime,
            transitTravelModes = modes,
            expectedProvider = rideProvider,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
            walkFallbackProvider = walkProvider,
        )
    }

    @Test
    fun `a short hop is answered with the walk and no ride is looked for`() {
        val japan = transit(MapProvider.TRANSITOUS, MapProvider.GOOGLE, 390)
        assertEquals(listOf("google walk"), asked)
        assertTrue(japan.walkFallback)
        assertEquals(MapProvider.GOOGLE, japan.provider)
        assertEquals("TEST_ONLY-v1", japan.regionDataVersion)

        provider.requests.clear()
        walk = amapWalk(600)
        assertEquals(MapProvider.AMAP, transit(MapProvider.AMAP, MapProvider.AMAP, 390).provider)
        assertEquals(listOf("amap walk"), asked)
    }

    @Test
    fun `a short hop with a long way round looks for a ride and falls back on the walk it has`() {
        walk = googleWalk(601)
        ride = googleRide()
        val found = transit(MapProvider.GOOGLE, MapProvider.GOOGLE, 390)
        assertEquals(listOf("google walk", "google ride"), asked)
        assertFalse(found.walkFallback)

        provider.requests.clear()
        ride = json("{}")
        val none = transit(MapProvider.GOOGLE, MapProvider.GOOGLE, 390)
        assertEquals(listOf("google walk", "google ride"), asked)
        assertTrue(none.walkFallback)
        assertEquals(601.0, none.distanceMeters, 0.0)
    }

    @Test
    fun `beyond a short hop only the ride is asked for`() {
        ride = googleRide()
        assertFalse(transit(MapProvider.GOOGLE, MapProvider.GOOGLE, 410).walkFallback)
        assertEquals(listOf("google ride"), asked)
        ride = json("{}")
        assertThrows(ApiException.NoRoute::class.java) { transit(MapProvider.GOOGLE, MapProvider.GOOGLE, 5_000) }
    }

    @Test
    fun `a walk with turns is one leg with the user's own key too, whatever a turn leaves out`() {
        ride = json(
            """{"routes":[{"legs":[{"steps":[
            {"travelMode":"WALK","distanceMeters":60,"staticDuration":"50s","navigationInstruction":{"instructions":"向北走"}},
            {"travelMode":"WALK","navigationInstruction":{"instructions":"右转"}},
            {"travelMode":"WALK","distanceMeters":340,"staticDuration":"270s","navigationInstruction":{"instructions":"左转"}},
            {"travelMode":"TRANSIT"}]}]}]}""",
        )
        val far = GeoPoint(ORIGIN.latitude + 0.1, ORIGIN.longitude)
        val legs = runBlocking {
            BackendTransitJourneyProvider(api()).journey(ORIGIN, far, TransitJourneyQuery(departureTime = "2026-08-10T01:00:00Z")).legs
        }

        assertEquals(listOf(TravelMode.WALK to 3, TravelMode.TRANSIT to 1), legs.map { it.mode to it.steps.size })
        assertEquals(400.0 to 320.0, legs.first().distanceMeters to legs.first().durationSeconds)
        assertEquals(listOf("向北走", "右转", "左转"), legs.first().steps.map { it.instruction })
    }

    @Test
    fun `a Japanese short hop is still planned without a Google key`() {
        ride = transitousRide()
        val found = transit(MapProvider.TRANSITOUS, MapProvider.GOOGLE, 390, api(FakeKeys()))
        assertEquals(listOf("transitous ride"), asked)
        assertEquals(MapProvider.TRANSITOUS, found.provider)
        assertFalse(found.walkFallback)
    }

    @Test
    fun `a walk that is slow or fails does not hold up the ride`() {
        ride = googleRide()
        for (useless in listOf(MockResponse().setResponseCode(500), googleWalk(100).setBodyDelay(4, TimeUnit.SECONDS))) {
            provider.requests.clear()
            walk = useless
            assertFalse(transit(MapProvider.GOOGLE, MapProvider.GOOGLE, 100).walkFallback)
            assertEquals(listOf("google walk", "google ride"), asked)
        }
    }

    @Test
    fun `only a missing ride is replaced by a walk`() {
        walk = googleWalk(900)
        ride = MockResponse().setResponseCode(500)
        assertThrows(ApiException.UpstreamUnavailable::class.java) { transit(MapProvider.GOOGLE, MapProvider.GOOGLE, 300) }
    }

    @Test
    fun `what AMap cannot do is refused, however short the trip`() {
        assertThrows(ApiException.InvalidArgument::class.java) {
            transit(MapProvider.AMAP, MapProvider.AMAP, 100, arrivalTime = "2026-08-10T01:00:00Z")
        }
        assertThrows(ApiException.InvalidArgument::class.java) {
            transit(MapProvider.AMAP, MapProvider.AMAP, 100, modes = setOf(TransitTravelMode.BUS))
        }
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `the matrix goes to the provider of the region and never to Transitous`() {
        walk = json("""[{"originIndex":0,"destinationIndex":1,"condition":"ROUTE_EXISTS","duration":"1s"}]""")
        val places = syntheticPlaces(2)
        val matrix = runBlocking {
            api().matrix(TravelMode.WALK, places, RouteObjective.FASTEST, null, MapProvider.GOOGLE, CoordinateSystem.WGS84)
        }
        assertEquals(MapProvider.GOOGLE to "TEST_ONLY-v1", matrix.provider to matrix.regionDataVersion)
        assertThrows(ApiException.InvalidArgument::class.java) {
            runBlocking {
                api().matrix(TravelMode.WALK, places, RouteObjective.FASTEST, null, MapProvider.TRANSITOUS, CoordinateSystem.WGS84)
            }
        }
    }

    @Test
    fun `a missing key names its service`() {
        val keyless = api(FakeKeys())
        for ((asked, service) in listOf(MapProvider.AMAP to KeyService.AMAP, MapProvider.GOOGLE to KeyService.GOOGLE)) {
            val failure = assertThrows(ApiException.KeyMissing::class.java) { transit(asked, asked, 5_000, keyless) }
            assertEquals(service, failure.service)
        }
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `without region data nothing is asked`() {
        assertThrows(ApiException.RegionDataOutdated::class.java) {
            transit(MapProvider.AMAP, null, 5_000, api(regions = null))
        }
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `a request that cannot be meant is refused`() {
        val api = api()
        fun ask(mode: TravelMode, places: Int, departureTime: String? = null, walkProvider: MapProvider? = null) =
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    api.route(
                        mode, syntheticPlaces(places), departureTime = departureTime, expectedProvider = MapProvider.GOOGLE,
                        expectedCoordinateSystem = CoordinateSystem.WGS84, walkFallbackProvider = walkProvider,
                    )
                }
            }
        ask(TravelMode.WALK, 1)
        ask(TravelMode.WALK, 13)
        ask(TravelMode.TRANSIT, 3)
        ask(TravelMode.WALK, 2, departureTime = "2026-08-10T01:00:00Z")
        ask(TravelMode.WALK, 2, walkProvider = MapProvider.GOOGLE)
        assertTrue(provider.requests.isEmpty())
    }

    private companion object {
        val ORIGIN = GeoPoint(30.0, 110.0)
        const val METERS_PER_DEGREE = 111_195.0

        fun googleWalk(meters: Int) =
            json("""{"routes":[{"distanceMeters":$meters,"duration":"60s","legs":[{"distanceMeters":$meters,"duration":"60s"}]}]}""")

        fun googleRide() = json("""{"routes":[{"distanceMeters":900,"duration":"60s","legs":[{"steps":[{"travelMode":"TRANSIT"}]}]}]}""")

        fun amapWalk(meters: Int) = amap(
            """"route":{"paths":[{"distance":"$meters","cost":{"duration":"100"},"steps":[{"polyline":"110,30;110.001,30.001"}]}]}""",
        )

        fun amapRide() = amap(
            """"route":{"transits":[{"distance":"900","cost":{"duration":"60"},"segments":[{"bus":{"buslines":[
            {"name":"L","polyline":{"polyline":"110,30;110.001,30.001"}}]}}]}]}""",
        )

        fun transitousRide() = json(
            """{"itineraries":[{"duration":60,"startTime":"2026-12-15T01:00:00Z","endTime":"2026-12-15T01:01:00Z","legs":[
            {"mode":"BUS","duration":60,"from":{},"to":{},"legGeometry":{"points":"","precision":6}}]}]}""",
        )
    }
}
