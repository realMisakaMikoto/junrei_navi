package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/**
 * A phone whose clock was set back takes its token for valid when the server has long given up on it.
 */
class BackendApiTokenTest {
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
    fun `a token the server turned down is renewed and the same request is sent again`() = runBlocking {
        val tokens = Tokens()
        server.enqueue(refusal())
        server.enqueue(MockResponse().setBody(ROUTE))

        assertEquals(1_000.0, api(tokens).walk().distanceMeters, 0.0)

        val (first, second) = List(2) { server.takeRequest() }
        assertEquals("Bearer $STALE", first.getHeader("Authorization"))
        assertEquals("Bearer $FRESH", second.getHeader("Authorization"))
        assertEquals(first.path, second.path)
        assertEquals(first.body.readUtf8(), second.body.readUtf8())
        assertEquals(1, tokens.renewals)
    }

    @Test
    fun `a renewed token that is turned down as well is reported and not followed by a third`() {
        val tokens = Tokens()
        repeat(3) { server.enqueue(refusal()) }

        val failure = assertThrows(ApiException.Unauthenticated::class.java) { runBlocking { api(tokens).walk() } }

        assertEquals(2, server.requestCount)
        assertEquals(1, tokens.renewals)
        val report = failure.stackTraceToString()
        listOf(STALE, FRESH, "Bearer", server.hostName + ":" + server.port).forEach { assertFalse(it, report.contains(it)) }
    }

    @Test
    fun `requests that wait for their turn go on with the renewed token`() = runBlocking {
        val tokens = Tokens()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.getHeader("Authorization") == "Bearer $FRESH") MockResponse().setBody(ROUTE) else refusal()
        }
        val api = api(tokens)

        val answers = List(4) { async { api.walk() } }.awaitAll()

        assertEquals(4, answers.size)
        assertEquals("only the first of them is turned down", 5, server.requestCount)
        assertEquals(1, tokens.renewals)
    }

    @Test
    fun `a token that runs out while the server asks for patience is renewed as well`() = runBlocking {
        val tokens = Tokens()
        server.enqueue(
            MockResponse().setResponseCode(429).setHeader("Retry-After", "1").setBody("""{"error":{"code":"RATE_LIMITED"}}"""),
        )
        server.enqueue(refusal())
        server.enqueue(MockResponse().setBody(ROUTE))

        api(tokens).walk()

        assertEquals(listOf("Bearer $STALE", "Bearer $STALE", "Bearer $FRESH"), List(3) { server.takeRequest().getHeader("Authorization") })
    }

    @Test
    fun `an access code is the same however often it is asked for, so it is sent once`() {
        repeat(2) { server.enqueue(refusal()) }

        assertThrows(ApiException.Unauthenticated::class.java) { runBlocking { api(IdTokenProvider { "TEST_ONLY_access_code" }).walk() } }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a token that cannot be renewed is reported with its cause`() {
        val offline = ApiException.Unauthenticated(IOException("no network"))
        server.enqueue(refusal())

        val failure = assertThrows(ApiException.Unauthenticated::class.java) {
            runBlocking { api(Tokens(failure = offline)).walk() }
        }

        assertSame(offline, failure)
        assertEquals(1, server.requestCount)
    }

    private fun api(tokens: IdTokenProvider) = BackendApi(
        httpClient = ApiHttpClient(UserAgentInterceptor("AnitabiNavigator", "test", "https://example.org")),
        tokenProvider = tokens,
        baseUrl = server.url("/").toString(),
        regionDataVersion = { REGION_VERSION },
        appVersion = "0.5.1",
        sleeper = {},
    )

    private suspend fun BackendApi.walk() = route(
        mode = TravelMode.WALK,
        locations = listOf(GeoPoint(35.0, 139.0), GeoPoint(35.1, 139.1)),
        expectedProvider = MapProvider.GOOGLE,
        expectedCoordinateSystem = CoordinateSystem.WGS84,
    )

    private fun refusal() = MockResponse().setResponseCode(401)
        .setBody("""{"error":{"code":"UNAUTHENTICATED","message":"Authentication is required."}}""")

    /** Gives out the stale token until somebody says that it was turned down. */
    private class Tokens(private val failure: ApiException? = null) : IdTokenProvider {
        private var current = STALE
        var renewals = 0
            private set

        override suspend fun idToken(): String = current

        override suspend fun tokenAfter(refused: String): String {
            failure?.let { throw it }
            if (refused == current) {
                renewals++
                current = FRESH
            }
            return current
        }
    }

    private companion object {
        const val STALE = "TEST_ONLY_stale"
        const val FRESH = "TEST_ONLY_fresh"
        const val REGION_VERSION = "TEST_ONLY-v1"
        const val ROUTE = """{"distanceMeters":1000,"durationSeconds":600,"legs":[],"provider":"GOOGLE",""" +
            """"coordinateSystem":"WGS84","regionDataVersion":"$REGION_VERSION"}"""
    }
}
