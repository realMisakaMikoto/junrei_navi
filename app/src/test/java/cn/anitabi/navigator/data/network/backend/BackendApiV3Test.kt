package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BackendApiV3Test {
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
            regionDataVersion = { REGION_VERSION },
            appVersion = "0.4.0",
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `v3 matrix sends policy headers and no client-selected provider fields`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"elements":[],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}""",
            ),
        )

        api.matrix(
            mode = TravelMode.WALK,
            coordinates = points(),
            objective = RouteObjective.FASTEST,
            expectedProvider = MapProvider.GOOGLE,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
        )

        val request = server.takeRequest()
        assertEquals("/v3/matrix", request.requestUrl?.encodedPath)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertEquals(REGION_VERSION, request.getHeader(BackendApi.REGION_DATA_VERSION_HEADER))
        assertEquals("0.4.0", request.getHeader(BackendApi.APP_VERSION_HEADER))
        val body = request.body.readUtf8()
        assertFalse(body.contains("provider"))
        assertFalse(body.contains("coordinateSystem"))
    }

    @Test
    fun `v3 Google route arrives in WGS84 with matching provider and version metadata`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC"}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}""",
            ),
        )

        val response = api.route(
            mode = TravelMode.DRIVE,
            locations = points(),
            expectedProvider = MapProvider.GOOGLE,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
        )

        assertEquals(MapProvider.GOOGLE, response.provider)
        assertEquals(CoordinateSystem.WGS84, response.coordinateSystem)
        assertEquals(REGION_VERSION, response.regionDataVersion)
        assertEquals("/v3/route", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun `v3 route refuses a provider other than the one the trip expects`() {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":1000,"durationSeconds":600,"legs":[],"provider":"AMAP","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}""",
            ),
        )

        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                api.route(
                    mode = TravelMode.TRANSIT,
                    locations = points(),
                    expectedProvider = MapProvider.TRANSITOUS,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
    }

    @Test
    fun `v3 missing metadata fails without a retry`() {
        server.enqueue(MockResponse().setBody("""{"distanceMeters":0,"durationSeconds":0,"legs":[]}"""))

        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                api.route(
                    mode = TravelMode.WALK,
                    locations = points(),
                    expectedProvider = MapProvider.GOOGLE,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `policy is an unauthenticated v3 bootstrap request`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"apiVersion":"3","regionDataVersion":"$REGION_VERSION","minimumAppVersion":"0.4.0","providers":{"google":"enabled","amap":"enabled","transitous":"enabled"}}""",
            ),
        )

        val policy = api.policy()

        assertEquals("3", policy.apiVersion)
        assertEquals(BackendProviderStatus.ENABLED, policy.providers.transitous)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v3/policy", request.requestUrl?.encodedPath)
        assertNull(request.getHeader("Authorization"))
        assertNull(request.getHeader(BackendApi.REGION_DATA_VERSION_HEADER))
        assertNull(request.getHeader(BackendApi.APP_VERSION_HEADER))
    }

    @Test
    fun `v3 stable upgrade error maps without a compatibility retry`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(426)
                .setBody("""{"error":{"code":"CLIENT_UPGRADE_REQUIRED"}}"""),
        )

        assertThrows(ApiException.ClientUpgradeRequired::class.java) {
            runBlocking {
                api.route(
                    mode = TravelMode.WALK,
                    locations = points(),
                    expectedProvider = MapProvider.GOOGLE,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `missing v3 endpoints are backend failures without compatibility retries`() {
        assertMissingEndpoint("/v3/policy") { api.policy() }
        assertMissingEndpoint("/v3/matrix") {
            api.matrix(
                mode = TravelMode.WALK,
                coordinates = points(),
                objective = RouteObjective.FASTEST,
                expectedProvider = MapProvider.GOOGLE,
                expectedCoordinateSystem = CoordinateSystem.WGS84,
            )
        }
        for (provider in listOf(MapProvider.GOOGLE, MapProvider.TRANSITOUS)) {
            assertMissingEndpoint("/v3/route") {
                api.route(
                    mode = TravelMode.WALK,
                    locations = points(),
                    expectedProvider = provider,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
    }

    @Test
    fun `HTML and unknown error 404s are backend failures and do not expose the response`() {
        val bodies = listOf(
            "<html>private deployment detail</html>",
            """{"error":{"code":"NOT_FOUND","message":"private deployment detail"}}""",
        )
        for (body in bodies) {
            server.enqueue(MockResponse().setResponseCode(404).setBody(body))

            val exception = assertThrows(ApiException.BackendUnavailable::class.java) {
                runBlocking { api.policy() }
            }

            assertFalse(exception.message.orEmpty().contains("private deployment detail"))
        }
        assertEquals(bodies.size, server.requestCount)
    }

    @Test
    fun `a gateway that answers in place of the server means that the server is down`() {
        val statuses = listOf(500, 502, 503, 504)
        for (status in statuses) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("<html>private deployment detail</html>"))

            val exception = assertThrows("HTTP $status", ApiException.BackendUnavailable::class.java) {
                runBlocking {
                    api.route(
                        mode = TravelMode.WALK,
                        locations = points(),
                        expectedProvider = MapProvider.GOOGLE,
                        expectedCoordinateSystem = CoordinateSystem.WGS84,
                    )
                }
            }

            assertFalse(exception.stackTraceToString().contains("private deployment detail"))
        }
        assertEquals(statuses.size, server.requestCount)
    }

    @Test
    fun `v3 documented no route and upstream failures retain their distinct meanings`() {
        val cases = listOf(
            Triple(404, "NO_ROUTE", ApiException.NoRoute::class.java),
            Triple(502, "UPSTREAM_UNAVAILABLE", ApiException.UpstreamUnavailable::class.java),
        )
        for ((status, code, exceptionType) in cases) {
            server.enqueue(
                MockResponse().setResponseCode(status)
                    .setBody("""{"error":{"code":"$code","message":"private provider detail"}}"""),
            )

            val exception = assertThrows(exceptionType) {
                runBlocking {
                    api.route(
                        mode = TravelMode.WALK,
                        locations = points(),
                        expectedProvider = MapProvider.GOOGLE,
                        expectedCoordinateSystem = CoordinateSystem.WGS84,
                    )
                }
            }

            assertFalse(exception.message.orEmpty().contains("private provider detail"))
        }
        assertEquals(cases.size, server.requestCount)
    }

    @Test
    fun `the walk header is sent only when a walk may stand in for the ride`() = runBlocking {
        server.enqueue(MockResponse().setBody(routeBody(provider = "TRANSITOUS")))
        server.enqueue(MockResponse().setBody(routeBody(provider = "TRANSITOUS")))

        val plain = transitRoute(walkFallbackProvider = null)
        val withFallback = transitRoute(walkFallbackProvider = MapProvider.GOOGLE)

        assertFalse(plain.walkFallback)
        assertFalse(withFallback.walkFallback)
        assertNull(server.takeRequest().getHeader(BackendApi.WALK_FALLBACK_HEADER))
        val request = server.takeRequest()
        assertEquals("1", request.getHeader(BackendApi.WALK_FALLBACK_HEADER))
        assertFalse(request.body.readUtf8().contains("walk", ignoreCase = true))
    }

    @Test
    fun `a served walk must come from the walking provider`() {
        server.enqueue(MockResponse().setBody(routeBody(provider = "GOOGLE", servedMode = "WALK")))
        val walk = runBlocking { transitRoute(walkFallbackProvider = MapProvider.GOOGLE) }
        assertTrue(walk.walkFallback)
        assertEquals(MapProvider.GOOGLE, walk.provider)

        assertInvalidTransit(routeBody(provider = "TRANSITOUS", servedMode = "WALK"), MapProvider.GOOGLE)
    }

    @Test
    fun `the official server may have Google plan a trip within Japan`() = runBlocking {
        for (provider in listOf(MapProvider.GOOGLE, MapProvider.TRANSITOUS)) {
            server.enqueue(MockResponse().setBody(routeBody(provider = provider.name)))
            val answer = transitRoute(walkFallbackProvider = MapProvider.GOOGLE)
            assertEquals(provider, answer.provider)
            assertFalse("a ride is not a walk", answer.walkFallback)
            assertEquals("1", server.takeRequest().getHeader(BackendApi.GOOGLE_TRANSIT_HEADER))
        }
        assertInvalidTransit(routeBody(provider = "AMAP"), MapProvider.GOOGLE)
    }

    @Test
    fun `nothing else than a trip within Japan may change its provider`() {
        val requests = listOf(
            Triple(TravelMode.TRANSIT, MapProvider.GOOGLE, "TRANSITOUS"),
            Triple(TravelMode.TRANSIT, MapProvider.GOOGLE, "BAIDU"),
            Triple(TravelMode.WALK, MapProvider.GOOGLE, "BAIDU"),
        )
        requests.forEach { (mode, expected, answered) ->
            server.enqueue(MockResponse().setBody(routeBody(provider = answered)))
            assertThrows(ApiException.InvalidResponse::class.java) {
                runBlocking {
                    api.route(
                        mode = mode,
                        locations = points(),
                        expectedProvider = expected,
                        expectedCoordinateSystem = CoordinateSystem.WGS84,
                    )
                }
            }
            assertNull(server.takeRequest().getHeader(BackendApi.GOOGLE_TRANSIT_HEADER))
        }
    }

    @Test
    fun `a served mode that was not asked for or is unknown is refused`() {
        assertInvalidTransit(routeBody(provider = "GOOGLE", servedMode = "WALK"), walkFallbackProvider = null)
        assertInvalidTransit(routeBody(provider = "GOOGLE", servedMode = "FERRY"), MapProvider.GOOGLE)
    }

    @Test
    fun `only transit can ask for a walk in its place`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                api.route(
                    mode = TravelMode.WALK,
                    locations = points(),
                    expectedProvider = MapProvider.GOOGLE,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                    walkFallbackProvider = MapProvider.GOOGLE,
                )
            }
        }
        assertEquals(0, server.requestCount)
    }

    private fun assertInvalidTransit(body: String, walkFallbackProvider: MapProvider?) {
        server.enqueue(MockResponse().setBody(body))
        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking { transitRoute(walkFallbackProvider) }
        }
    }

    private suspend fun transitRoute(walkFallbackProvider: MapProvider?) = api.route(
        mode = TravelMode.TRANSIT,
        locations = points(),
        departureTime = "2026-07-29T09:00:00+09:00",
        expectedProvider = MapProvider.TRANSITOUS,
        expectedCoordinateSystem = CoordinateSystem.WGS84,
        walkFallbackProvider = walkFallbackProvider,
    )

    @Test
    fun `the official server is told when the first point is only a start`() = runBlocking {
        server.enqueue(MockResponse().setBody(matrixBody()))
        server.enqueue(MockResponse().setBody(matrixBody()))

        askMatrix(api, firstIsOriginOnly = true)
        askMatrix(api, firstIsOriginOnly = false)

        assertTrue(server.takeRequest().body.readUtf8().contains(""""firstIsOriginOnly":true"""))
        assertFalse("without it the request is the one older servers know", server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
    }

    @Test
    fun `a user's own server is never told, as it may be older than the field`() = runBlocking {
        val ownServer = BackendApi(
            httpClient = ApiHttpClient(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org")),
            tokenProvider = IdTokenProvider { "TEST_ONLY_access_code" },
            baseUrl = server.url("/").toString(),
            regionDataVersion = { REGION_VERSION },
            appVersion = "0.5.0",
            declaresProvider = true,
        )
        server.enqueue(MockResponse().setBody(matrixBody()))

        askMatrix(ownServer, firstIsOriginOnly = true)

        assertFalse(server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
    }

    @Test
    fun `a server that refuses the field gets the full square, then and from then on`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"code":"INVALID_ARGUMENT","message":"The request is invalid."}}"""),
        )
        server.enqueue(MockResponse().setBody(matrixBody()))
        server.enqueue(MockResponse().setBody(matrixBody()))

        val answer = askMatrix(api, firstIsOriginOnly = true)
        askMatrix(api, firstIsOriginOnly = true)

        assertEquals(1, answer.elements.size)
        assertEquals(3, server.requestCount)
        assertTrue(server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
        assertFalse(server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
        assertFalse(server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
    }

    @Test
    fun `a request refused with and without the field keeps the field for the next one`() = runBlocking {
        repeat(2) {
            server.enqueue(
                MockResponse().setResponseCode(400)
                    .setBody("""{"error":{"code":"INVALID_ARGUMENT","message":"The request is invalid."}}"""),
            )
        }
        server.enqueue(MockResponse().setBody(matrixBody()))

        assertThrows(ApiException.InvalidArgument::class.java) { runBlocking { askMatrix(api, firstIsOriginOnly = true) } }
        askMatrix(api, firstIsOriginOnly = true)

        assertEquals(3, server.requestCount)
        assertTrue(server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
        assertFalse(server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
        assertTrue("the server knows the field, it refused something else", server.takeRequest().body.readUtf8().contains("firstIsOriginOnly"))
    }

    @Test
    fun `a refusal of a full square is not asked again`() {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"code":"INVALID_ARGUMENT","message":"The request is invalid."}}"""),
        )

        assertThrows(ApiException.InvalidArgument::class.java) { runBlocking { askMatrix(api, firstIsOriginOnly = false) } }
        assertEquals(1, server.requestCount)
    }

    private suspend fun askMatrix(routes: BackendApi, firstIsOriginOnly: Boolean) = routes.matrix(
        mode = TravelMode.WALK,
        coordinates = points(),
        objective = RouteObjective.FASTEST,
        expectedProvider = MapProvider.GOOGLE,
        expectedCoordinateSystem = CoordinateSystem.WGS84,
        firstIsOriginOnly = firstIsOriginOnly,
    )

    private fun matrixBody(): String =
        """{"elements":[{"originIndex":0,"destinationIndex":1,"status":"OK","distanceMeters":10,"durationSeconds":8}],""" +
            """"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}"""

    private fun routeBody(provider: String, servedMode: String? = null): String {
        val served = servedMode?.let { ""","servedMode":"$it"""" }.orEmpty()
        return """{"distanceMeters":500,"durationSeconds":400,"legs":[],"provider":"$provider",""" +
            """"coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"$served}"""
    }

    private fun assertMissingEndpoint(path: String, request: suspend () -> Unit) {
        val countBefore = server.requestCount
        server.enqueue(
            MockResponse().setResponseCode(404)
                .setBody("""{"message":"Not Found","error":"Not Found","statusCode":404}"""),
        )

        assertThrows(ApiException.BackendUnavailable::class.java) { runBlocking { request() } }

        assertEquals(countBefore + 1, server.requestCount)
        assertEquals(path, server.takeRequest().requestUrl?.encodedPath)
    }

    private fun points() = listOf(GeoPoint(35.0, 139.0), GeoPoint(35.1, 139.1))

    private companion object {
        const val REGION_VERSION = "TEST_ONLY-region-v1"
    }
}
