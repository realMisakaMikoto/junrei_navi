package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class OwnServerRoutesApiTest {
    private val server = MockWebServer()
    private val stored = MutableStateFlow(mapOf(KeyService.OWN_SERVER to ApiKey("https://routes.example.org#$CODE")))
    private val keys = object : ApiKeys {
        override val keys get() = stored
    }
    private val connected = mutableListOf<String>()
    private val json = Json { ignoreUnknownKeys = true }

    // The address is the test server's, for a connection code never holds one without HTTPS.
    private val api = OwnServerRoutesApi(keys) { code ->
        connected += code.address
        client(token = code.accessCode, declaresProvider = true)
    }

    private fun client(token: String, declaresProvider: Boolean) = BackendApi(
        httpClient = createOwnServerHttpClient(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org"), json),
        tokenProvider = { token },
        json = json,
        baseUrl = server.url("/").toString(),
        regionDataVersion = { "TEST_ONLY-v1" },
        appVersion = "0.5.0",
        declaresProvider = declaresProvider,
    )

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    private fun askRoute(provider: MapProvider = MapProvider.TRANSITOUS, routes: RoutesApi = api) = runBlocking {
        routes.route(
            mode = TravelMode.TRANSIT,
            locations = PLACES,
            departureTime = null,
            arrivalTime = null,
            transitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
            transitTravelModes = emptySet(),
            expectedProvider = provider,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
            walkFallbackProvider = MapProvider.GOOGLE,
        )
    }

    private fun refusal(status: Int, code: String) =
        MockResponse().setResponseCode(status).setBody("""{"error":{"code":"$code","message":"x"}}""")

    @Test
    fun `the server gets the access code and is told the provider`() {
        server.enqueue(MockResponse().setBody(ROUTE))
        assertEquals(MapProvider.TRANSITOUS, askRoute().provider)
        with(server.takeRequest()) {
            assertEquals("/v3/route", path)
            assertEquals("Bearer $CODE", getHeader("Authorization"))
            assertEquals("TRANSITOUS", getHeader("X-Anitabi-Provider"))
            assertEquals("1", getHeader("X-Anitabi-Walk-Fallback"))
            assertEquals("0.5.0", getHeader("X-Anitabi-App-Version"))
        }

        server.enqueue(
            MockResponse().setBody(
                """{"elements":[],"provider":"AMAP","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        runBlocking {
            api.matrix(TravelMode.WALK, PLACES, RouteObjective.FASTEST, null, MapProvider.AMAP, CoordinateSystem.WGS84)
        }
        assertEquals("AMAP", server.takeRequest().getHeader("X-Anitabi-Provider"))
        assertEquals("one client for one code", listOf("https://routes.example.org"), connected)
    }

    @Test
    fun `only the official server is offered Japanese trips planned by Google`() {
        server.enqueue(MockResponse().setBody(ROUTE))
        askRoute()
        assertNull(server.takeRequest().getHeader("X-Anitabi-Google-Transit"))
        server.enqueue(MockResponse().setBody(ROUTE.replace("TRANSITOUS", "GOOGLE")))
        val failure = assertThrows(ApiException.OwnServer::class.java) { askRoute() }
        assertEquals(OwnServerProblem.NOT_WORKING, failure.problem)
    }

    @Test
    fun `the official client names no provider`() {
        server.enqueue(MockResponse().setBody(ROUTE))
        askRoute(routes = client(token = "official", declaresProvider = false))
        assertNull(server.takeRequest().getHeader("X-Anitabi-Provider"))
    }

    @Test
    fun `the test says which providers the server has keys for`() {
        server.enqueue(
            MockResponse().setBody(
                """{"apiVersion":"3","providers":{"google":"disabled","amap":"enabled","transitous":"enabled"}}""",
            ),
        )
        assertEquals(setOf(MapProvider.AMAP, MapProvider.TRANSITOUS), runBlocking { api.check() })
        with(server.takeRequest()) {
            assertEquals("/v3/access", path)
            assertEquals("{}", body.readUtf8())
        }
    }

    @Test
    fun `a server that refuses the test itself is at fault and not the trip`() {
        for (answer in listOf(refusal(400, "INVALID_ARGUMENT"), MockResponse().setResponseCode(400).setBody("bad request"))) {
            server.enqueue(answer)
            val failure = assertThrows(ApiException.OwnServer::class.java) { runBlocking { api.check() } }
            assertEquals(OwnServerProblem.NOT_WORKING, failure.problem)
        }
        server.enqueue(refusal(400, "INVALID_ARGUMENT"))
        assertThrows("a trip can be wrong", ApiException.InvalidArgument::class.java) { askRoute() }
    }

    @Test
    fun `what is wrong is told as the server's trouble and never as the official one's`() {
        val expected = listOf(
            refusal(503, "PROVIDER_DISABLED") to OwnServerProblem.PROVIDER_OFF,
            refusal(503, "UPSTREAM_UNAVAILABLE") to OwnServerProblem.UPSTREAM,
            refusal(429, "QUOTA_EXHAUSTED") to OwnServerProblem.QUOTA,
            refusal(503, "BACKEND_UNAVAILABLE") to OwnServerProblem.NOT_WORKING,
            MockResponse().setResponseCode(502).setBody("bad gateway") to OwnServerProblem.NOT_WORKING,
            MockResponse().setResponseCode(404).setBody("nothing here") to OwnServerProblem.NOT_WORKING,
            MockResponse().setBody("<html>a web page</html>") to OwnServerProblem.NOT_WORKING,
        )
        for ((answer, problem) in expected) {
            server.enqueue(answer)
            val failure = assertThrows(ApiException.OwnServer::class.java) { askRoute(MapProvider.GOOGLE) }
            assertEquals(problem, failure.problem)
            assertEquals(MapProvider.GOOGLE, failure.provider)
        }
        server.shutdown()
        assertEquals(
            OwnServerProblem.UNREACHABLE,
            assertThrows(ApiException.OwnServer::class.java) { askRoute() }.problem,
        )
    }

    @Test
    fun `a refused code is a matter of the code, and a trip without a route stays one`() {
        server.enqueue(refusal(401, "UNAUTHENTICATED"))
        val refused = assertThrows(ApiException.KeyRejected::class.java) { askRoute() }
        assertEquals(KeyService.OWN_SERVER to KeyProblem.INVALID, refused.service to refused.problem)
        server.enqueue(refusal(404, "NO_ROUTE"))
        assertThrows(ApiException.NoRoute::class.java) { askRoute() }
        server.enqueue(refusal(426, "CLIENT_UPGRADE_REQUIRED"))
        assertThrows(ApiException.ClientUpgradeRequired::class.java) { askRoute() }
    }

    @Test
    fun `without a code nothing is asked, and a new code is used at once`() {
        stored.value = emptyMap()
        assertEquals(KeyService.OWN_SERVER, assertThrows(ApiException.KeyMissing::class.java) { askRoute() }.service)
        assertEquals(0, server.requestCount)

        for (host in listOf("one", "two")) {
            stored.value = mapOf(KeyService.OWN_SERVER to ApiKey("https://$host.example.org#$CODE"))
            server.enqueue(MockResponse().setBody(ROUTE))
            askRoute()
        }
        assertEquals(listOf("https://one.example.org", "https://two.example.org"), connected)
    }

    @Test
    fun `a redirect is not followed, so nobody else gets the code or the places`() {
        MockWebServer().use { other ->
            other.start()
            for (status in listOf(301, 302, 307, 308)) {
                server.enqueue(MockResponse().setResponseCode(status).setHeader("Location", other.url("/v3/route")))
                assertEquals(
                    OwnServerProblem.NOT_WORKING,
                    assertThrows(ApiException.OwnServer::class.java) { askRoute() }.problem,
                )
            }
            assertEquals(0, other.requestCount)
        }
    }

    @Test
    fun `no failure carries the access code`() {
        server.enqueue(refusal(503, "UPSTREAM_UNAVAILABLE"))
        val failure = assertThrows(ApiException.OwnServer::class.java) { askRoute() }
        assertFalse(failure.stackTraceToString().contains(CODE))
    }

    private companion object {
        val CODE = "TEST_ONLY-".repeat(4)
        val PLACES = listOf(GeoPoint(35.0, 139.0), GeoPoint(35.1, 139.1))
        const val ROUTE = """{"distanceMeters":1000,"durationSeconds":600,"legs":[],"provider":"TRANSITOUS",""" +
            """"coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}"""
    }
}
