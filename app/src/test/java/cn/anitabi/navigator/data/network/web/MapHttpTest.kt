package cn.anitabi.navigator.data.network.web

import cn.anitabi.navigator.core.model.QueryPause
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.direct.StartLimiter
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class MapHttpTest {
    private val url = "https://map.baidu.com/?test=private-word".toHttpUrl()
    private val agent = UserAgentInterceptor("Maps", "test", "https://example.org")
    private var calls = 0

    private fun http(body: String = "{}", type: String = "application/json", code: Int = 200): MapHttp {
        val builder = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls++
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertFalse(request.headers.names().any { it.startsWith("X-Anitabi-") })
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body(body.toResponseBody(type.toMediaType()))
                .header("Location", "https://example.org").build()
        }
        return MapHttp(agent, url.host, 144, true, builder)
    }

    @Test fun onlyTheFixedHttpsOriginMayBeAsked() = runBlocking {
        val client = http()
        for (v in listOf("http://map.baidu.com/", "https://map.baidu.com.example.org/", "https://map.baidu.com:1234/",
            "https://person@map.baidu.com/")) {
            assertTrue(runCatching { client.get(v.toHttpUrl()) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(0, calls)
        assertEquals("{}", client.get(url))
        assertEquals(1, calls)
    }

    @Test fun refuseRedirectsPagesAndOversizeBodiesWithNoDetailInErrors() = runBlocking {
        suspend fun failure(api: MapHttp): MapFailure.Kind {
            val failure = runCatching { api.get(url) }.exceptionOrNull() as MapFailure
            assertFalse(failure.toString().contains("private-word"))
            return failure.kind
        }
        assertEquals(MapFailure.Kind.REFUSED, failure(http(code = 302)))
        assertEquals(1, calls)
        assertEquals(MapFailure.Kind.REFUSED, failure(http("<html>unrecognized</html>", "text/html")))
        assertEquals(MapFailure.Kind.CHECK, failure(http("<html>安全验证</html>", "text/html", 403)))
        assertEquals(MapFailure.Kind.CHECK, failure(http("""{"result":{"anti_session":{"need_recaptcha":true}}}""", code = 403)))
        assertEquals(MapFailure.Kind.REFUSED, failure(http(code = 429)))
        assertEquals(MapFailure.Kind.UNAVAILABLE, failure(http(code = 502)))
        assertEquals(MapFailure.Kind.CHANGED, failure(http("x".repeat(145))))
    }

    @Test fun onlyTransportInterruptionsAreMarkedForRouteRetry() = runBlocking {
        val builder = OkHttpClient.Builder().addInterceptor { throw java.net.SocketException("private-word") }
        val client = MapHttp(agent, url.host, 144, true, builder)
        val failure = runCatching { client.get(url) }.exceptionOrNull() as MapFailure
        assertTrue(failure.transientConnection)
        assertEquals(MapFailure.Detail.CONNECTION, failure.detail)
        assertFalse(failure.toString().contains("private-word"))
        assertNull(failure.cause)
        for (code in listOf(403, 429, 502)) {
            val response = runCatching { http(code = code).get(url) }.exceptionOrNull() as MapFailure
            assertFalse(response.transientConnection)
        }
    }

    @Test fun theThreeSourcesPauseIndependentlyAndRespectTheDailyBoundary() = runBlocking {
        var now = 0L
        val places = MapLimit(20, 2, { now })
        val routes = MapLimit(20, 10, { now })
        val bus = MapLimit(20, 10, { now })
        suspend fun kind(limit: MapLimit, request: suspend () -> String): MapFailure.Kind? =
            (runCatching { limit.run(1_000, request) }.exceptionOrNull() as? MapFailure)?.kind
        assertEquals(MapFailure.Kind.REFUSED, kind(places) { throw MapFailure(MapFailure.Kind.REFUSED) })
        assertEquals(QueryPause(QueryPause.Cause.REFUSED, 30 * 60_000L), places.pause())
        assertEquals(MapFailure.Kind.PAUSED, kind(places) { error("no work during cooldown") })
        assertNull(kind(routes) { "ok" })
        assertNull(kind(bus) { "ok" })
        now += 31 * 60_000
        assertNull(places.pause())
        assertNull(kind(places) { "ok" })
        assertEquals(QueryPause(QueryPause.Cause.DAILY_LIMIT, 86_400_000L), places.pause())
        assertEquals(MapFailure.Kind.PAUSED, kind(places) { error("daily budget exhausted") })
        now += 86_400_000
        assertNull(kind(places) { "ok" })
        repeat(3) { assertEquals(MapFailure.Kind.UNAVAILABLE, kind(bus) { unavailable() }) }
        assertEquals(QueryPause(QueryPause.Cause.FAILURES, now + 300_000L), bus.pause())
        assertEquals(MapFailure.Kind.PAUSED, kind(bus) { error("retry storm") })
        assertNull(kind(routes) { "ok" })
        now += 300_000L
        assertNull(bus.pause())
    }

    @Test fun dnsAndTlsAreDistinguishableWithoutSavingAnAddress() = runBlocking {
        for ((cause, expected) in listOf(
            UnknownHostException("private-word") to MapFailure.Detail.DNS,
            SSLHandshakeException("private-word") to MapFailure.Detail.SECURE_CONNECTION,
        )) {
            val client = MapHttp(agent, url.host, 144, true, OkHttpClient.Builder().addInterceptor { throw cause })
            val failure = runCatching { client.get(url) }.exceptionOrNull() as MapFailure
            assertEquals(expected, failure.detail)
            assertEquals(expected == MapFailure.Detail.DNS, failure.transientConnection)
            assertFalse(failure.toString().contains("private-word"))
            assertNull(failure.cause)
        }
    }

    @Test fun aTimeoutBeforeARequestCanStartNeverPausesTheWholeTrip() = runBlocking {
        var now = 0L
        val limit = MapLimit(1, 2, { now }, StartLimiter(1, { now }))
        assertTrue(limit.run(1_000) { true })
        repeat(3) {
            val failure = runCatching { limit.run(10) { error("still in queue") } }.exceptionOrNull() as MapFailure
            assertEquals(MapFailure.Detail.TIMEOUT, failure.detail)
        }
        assertNull(limit.pause())
        now += 1_000L
        assertTrue(limit.run(1_000) { true })
        assertEquals(QueryPause.Cause.DAILY_LIMIT, limit.pause()?.cause)
    }

    @Test fun aLateResponseTimesOutButCallerCancellationPassesThrough() = runBlocking {
        val limit = MapLimit(10, 20)
        val timeout = runCatching { limit.run(10) { delay(500); "late" } }.exceptionOrNull()
        assertEquals(MapFailure.Kind.UNAVAILABLE, (timeout as MapFailure).kind)
        assertEquals(MapFailure.Detail.TIMEOUT, timeout.detail)
        val cancelled = runCatching { limit.run(500) { throw CancellationException() } }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
    }
}
