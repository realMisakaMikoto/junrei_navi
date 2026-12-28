package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class TransitLiveApiTest {
    private lateinit var server: MockWebServer
    private val agent = UserAgentInterceptor("Test", "1.0", "https://example.com")
    private val tokens = object : IdTokenProvider {
        override suspend fun idToken() = "token"
        override suspend fun tokenAfter(refused: String) = "renewed"
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun api(version: String? = "regions") = OfficialTransitLiveApi(
        httpClient = createTransitLiveHttpClient(agent, ApiHttpClient.defaultJson),
        tokenProvider = tokens,
        baseUrl = server.url("/").toString(),
        regionDataVersion = { version },
        appVersion = "9.8.7",
    )

    private fun refusal(status: Int, code: String) =
        MockResponse().setResponseCode(status).setBody("""{"error":{"code":"$code","message":"no"}}""")

    @Test
    fun `the ride is sent signed in and with the versions, and the arrival time and stop distance are read`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"provider":"CHELAILE","etaSeconds":120,"nextEtaSeconds":600,"stopsAway":2,"observedAt":"then"}"""))
        assertEquals(BackendTransitLiveResponse(120, "then", stopsAway = 2), api().arrival(RIDE))
        val request = server.takeRequest()
        assertEquals("POST /v3/transit/live HTTP/1.1", request.requestLine)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertEquals("9.8.7", request.getHeader("X-Anitabi-App-Version"))
        assertEquals("regions", request.getHeader("X-Anitabi-Region-Data-Version"))
        assertEquals(
            Json.parseToJsonElement(
                """{"lineName":"156路","departureStop":"天马","arrivalStop":"阳光",
                "boarding":{"latitude":28.17,"longitude":112.94},"alighting":{"latitude":28.15,"longitude":112.93}}""",
            ),
            Json.parseToJsonElement(request.body.readUtf8()),
        )
    }

    @Test
    fun `an answer without a time is no failure`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"provider":"CHELAILE"}"""))
        assertEquals(BackendTransitLiveResponse(), api().arrival(RIDE))
    }

    @Test
    fun `a token the server turned down is renewed once`() = runBlocking {
        server.enqueue(refusal(401, "UNAUTHENTICATED"))
        server.enqueue(MockResponse().setBody("""{"etaSeconds":1}"""))
        assertEquals(1L, api().arrival(RIDE).etaSeconds)
        server.takeRequest()
        assertEquals("Bearer renewed", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `a server that does not have it is not asked again`() = runBlocking {
        for (answer in listOf(MockResponse().setResponseCode(404), refusal(503, "BACKEND_UNAVAILABLE"))) {
            val before = server.requestCount
            server.enqueue(answer)
            val api = api()
            repeat(3) { assertEquals(BackendTransitLiveResponse(), api.arrival(RIDE)) }
            assertEquals(before + 1, server.requestCount)
        }
    }

    @Test
    fun `a failure that passes only counts for this once`() = runBlocking {
        val passing = listOf(
            refusal(503, "UPSTREAM_UNAVAILABLE") to ApiException.UpstreamUnavailable::class.java,
            refusal(429, "QUOTA_EXHAUSTED") to ApiException.QuotaExhausted::class.java,
            refusal(429, "RATE_LIMITED") to ApiException.RateLimited::class.java,
            // Nobody named the error: the server is being restarted behind its proxy.
            MockResponse().setResponseCode(502) to ApiException.BackendUnavailable::class.java,
        )
        val api = api()
        for ((answer, failure) in passing) {
            server.enqueue(answer)
            assertThrows(failure) { runBlocking { api.arrival(RIDE) } }
        }
        server.enqueue(MockResponse().setBody("""{"etaSeconds":60}"""))
        assertEquals(60L, api.arrival(RIDE).etaSeconds)
    }

    @Test
    fun `without region data nothing is sent`() {
        assertThrows(ApiException.RegionDataOutdated::class.java) { runBlocking { api(version = null).arrival(RIDE) } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `it does not wait behind a route that is being planned`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = if (request.path == "/v3/route") {
                MockResponse().setBody("{}").setHeadersDelay(3, TimeUnit.SECONDS)
            } else {
                MockResponse().setBody("""{"etaSeconds":60}""")
            }
        }
        val routes = BackendApi(
            httpClient = createRouteServerHttpClient(agent, ApiHttpClient.defaultJson),
            tokenProvider = tokens,
            baseUrl = server.url("/").toString(),
            regionDataVersion = { "regions" },
        )
        val route = async {
            runCatching {
                routes.route(
                    TravelMode.WALK, listOf(GeoPoint(1.0, 1.0), GeoPoint(1.1, 1.1)),
                    expectedProvider = MapProvider.AMAP, expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
        assertEquals("/v3/route", server.takeRequestAsync().path)
        assertEquals(60L, withTimeout(2_000) { api().arrival(RIDE) }.etaSeconds)
        route.cancel()
    }

    private suspend fun MockWebServer.takeRequestAsync(): RecordedRequest =
        withContext(Dispatchers.IO) { requireNotNull(takeRequest(5, TimeUnit.SECONDS)) }

    @Test
    fun `only who uses the official server ever makes its client`() = runBlocking {
        var source = RouteSource.OWN_KEYS
        var made = 0
        val api = SelectedTransitLiveApi({ source }) {
            made += 1
            TransitLiveApi { BackendTransitLiveResponse(etaSeconds = 5) }
        }
        assertEquals(BackendTransitLiveResponse(), api.arrival(RIDE))
        source = RouteSource.OWN_SERVER
        assertEquals(BackendTransitLiveResponse(), api.arrival(RIDE))
        assertEquals(0, made)
        source = RouteSource.OFFICIAL
        repeat(2) { assertEquals(5L, api.arrival(RIDE).etaSeconds) }
        assertEquals(1, made)
    }

    private companion object {
        val RIDE = TransitLiveRequest(
            lineName = "156路", departureStop = "天马", arrivalStop = "阳光",
            boarding = BackendCoordinate(28.17, 112.94), alighting = BackendCoordinate(28.15, 112.93),
        )
    }
}
