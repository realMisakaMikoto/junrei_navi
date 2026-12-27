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

class BackendApiBaiduTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `official AMap routes of every mode ask for Baidu and accept either source`() = runBlocking {
        val api = api()
        for (mode in TravelMode.entries) {
            for (answered in listOf(MapProvider.AMAP, MapProvider.BAIDU)) {
                server.enqueue(MockResponse().setBody(routeBody(answered.name)))
                val response = api.route(
                    mode = mode,
                    locations = POINTS,
                    departureTime = null,
                    expectedProvider = MapProvider.AMAP,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )

                assertEquals(answered, response.provider)
                with(server.takeRequest()) {
                    assertEquals("/v3/route", path)
                    assertEquals("1", getHeader(BackendApi.BAIDU_HEADER))
                    assertNull(getHeader(BackendApi.PROVIDER_HEADER))
                    assertNull(getHeader(BackendApi.GOOGLE_TRANSIT_HEADER))
                }
            }
        }
    }

    @Test
    fun `the matrix never asks for Baidu and accepts only AMap for an AMap request`() = runBlocking {
        val api = api()
        server.enqueue(MockResponse().setBody(matrixBody("AMAP")))
        val matrix = api.matrix(
            mode = TravelMode.WALK,
            coordinates = POINTS,
            objective = RouteObjective.FASTEST,
            expectedProvider = MapProvider.AMAP,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
        )
        assertEquals(MapProvider.AMAP, matrix.provider)
        assertNull(server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))

        server.enqueue(MockResponse().setBody(matrixBody("BAIDU")))
        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                api.matrix(
                    mode = TravelMode.WALK,
                    coordinates = POINTS,
                    objective = RouteObjective.FASTEST,
                    expectedProvider = MapProvider.AMAP,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
        assertNull(server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))
    }

    @Test
    fun `Baidu may answer an AMap walk fallback and old AMap walks still pass`() = runBlocking {
        val api = api()
        for (answered in listOf("BAIDU", "AMAP")) {
            server.enqueue(MockResponse().setBody(routeBody(answered, servedMode = "WALK")))
            val response = api.route(
                mode = TravelMode.TRANSIT,
                locations = POINTS,
                departureTime = null,
                expectedProvider = MapProvider.AMAP,
                expectedCoordinateSystem = CoordinateSystem.WGS84,
                walkFallbackProvider = MapProvider.AMAP,
            )

            assertEquals(MapProvider.valueOf(answered), response.provider)
            assertTrue(response.walkFallback)
            with(server.takeRequest()) {
                assertEquals("1", getHeader(BackendApi.BAIDU_HEADER))
                assertEquals("1", getHeader(BackendApi.WALK_FALLBACK_HEADER))
                assertNull(getHeader(BackendApi.PROVIDER_HEADER))
            }
        }
    }

    @Test
    fun `only an AMap route request asks for Baidu and other expected providers keep their old acceptance`() {
        val api = api()
        val refused = listOf(
            Triple(TravelMode.WALK, MapProvider.GOOGLE, "BAIDU"),
            Triple(TravelMode.TRANSIT, MapProvider.TRANSITOUS, "BAIDU"),
            Triple(TravelMode.TRANSIT, MapProvider.GOOGLE, "BAIDU"),
            Triple(TravelMode.DRIVE, MapProvider.AMAP, "GOOGLE"),
            Triple(TravelMode.WALK, MapProvider.BAIDU, "AMAP"),
        )
        for ((mode, expected, answered) in refused) {
            server.enqueue(MockResponse().setBody(routeBody(answered)))
            assertThrows("$mode from $expected was answered by $answered", ApiException.InvalidResponse::class.java) {
                runBlocking {
                    api.route(
                        mode = mode,
                        locations = POINTS,
                        departureTime = null,
                        expectedProvider = expected,
                        expectedCoordinateSystem = CoordinateSystem.WGS84,
                    )
                }
            }
            val baiduHeader = server.takeRequest().getHeader(BackendApi.BAIDU_HEADER)
            if (expected == MapProvider.AMAP) {
                assertEquals("the request opted in even though its answer was refused", "1", baiduHeader)
            } else {
                assertNull("$expected was not offered Baidu", baiduHeader)
            }
        }

        server.enqueue(MockResponse().setBody(routeBody("GOOGLE")))
        val google = runBlocking {
            api.route(
                mode = TravelMode.WALK,
                locations = POINTS,
                departureTime = null,
                expectedProvider = MapProvider.GOOGLE,
                expectedCoordinateSystem = CoordinateSystem.WGS84,
            )
        }
        assertEquals(MapProvider.GOOGLE, google.provider)
        assertNull(server.takeRequest().getHeader(BackendApi.BAIDU_HEADER))
    }

    @Test
    fun `a user's own server keeps the provider header and is never offered Baidu`() = runBlocking {
        val ownServer = api(declaresProvider = true)
        server.enqueue(MockResponse().setBody(routeBody("AMAP")))
        val old = ownServer.route(
            mode = TravelMode.DRIVE,
            locations = POINTS,
            departureTime = null,
            expectedProvider = MapProvider.AMAP,
            expectedCoordinateSystem = CoordinateSystem.WGS84,
        )
        assertEquals(MapProvider.AMAP, old.provider)
        with(server.takeRequest()) {
            assertNull(getHeader(BackendApi.BAIDU_HEADER))
            assertEquals("AMAP", getHeader(BackendApi.PROVIDER_HEADER))
        }

        server.enqueue(MockResponse().setBody(routeBody("BAIDU")))
        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                ownServer.route(
                    mode = TravelMode.DRIVE,
                    locations = POINTS,
                    departureTime = null,
                    expectedProvider = MapProvider.AMAP,
                    expectedCoordinateSystem = CoordinateSystem.WGS84,
                )
            }
        }
        with(server.takeRequest()) {
            assertNull(getHeader(BackendApi.BAIDU_HEADER))
            assertEquals("AMAP", getHeader(BackendApi.PROVIDER_HEADER))
        }
    }

    private fun api(declaresProvider: Boolean = false) = BackendApi(
        httpClient = ApiHttpClient(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org")),
        tokenProvider = IdTokenProvider { "test-token" },
        baseUrl = server.url("/").toString(),
        regionDataVersion = { REGION_VERSION },
        appVersion = "test",
        declaresProvider = declaresProvider,
    )

    private fun routeBody(provider: String, servedMode: String? = null): String {
        val served = servedMode?.let { ""","servedMode":"$it"""" }.orEmpty()
        return """{"distanceMeters":500,"durationSeconds":400,"legs":[],"provider":"$provider",""" +
            """"coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"$served}"""
    }

    private fun matrixBody(provider: String): String =
        """{"elements":[],"provider":"$provider","coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}"""

    private companion object {
        const val REGION_VERSION = "TEST_ONLY-region-v1"
        val POINTS = listOf(GeoPoint(30.0, 120.0), GeoPoint(30.1, 120.1))
    }
}
