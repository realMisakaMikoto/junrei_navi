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
import org.junit.Assert.assertThrows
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
    fun `neither a legacy nor a new domestic route or matrix may reach any server`() {
        for (declared in listOf(false, true)) {
            val client = api(declared)
            for (provider in listOf(MapProvider.AMAP, MapProvider.BAIDU)) {
                for (mode in TravelMode.entries) {
                    assertThrows(ApiException.InvalidArgument::class.java) {
                        runBlocking {
                            client.route(mode, POINTS, expectedProvider = provider, expectedCoordinateSystem = CoordinateSystem.WGS84)
                        }
                    }
                    if (mode != TravelMode.TRANSIT) {
                        assertThrows(ApiException.InvalidArgument::class.java) {
                            runBlocking { client.matrix(mode, POINTS, RouteObjective.FASTEST, null, provider, CoordinateSystem.WGS84) }
                        }
                    }
                }
            }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a foreign route rejects a mainland answer`() {
        for (provider in listOf("AMAP", "BAIDU")) {
            server.enqueue(MockResponse().setBody(routeBody(provider)))
            assertThrows(ApiException.InvalidResponse::class.java) {
                runBlocking {
                    api().route(TravelMode.WALK, POINTS, expectedProvider = MapProvider.GOOGLE, expectedCoordinateSystem = CoordinateSystem.WGS84)
                }
            }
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

    private companion object {
        const val REGION_VERSION = "TEST_ONLY-region-v1"
        val POINTS = listOf(GeoPoint(30.0, 120.0), GeoPoint(30.1, 120.1))
    }
}
