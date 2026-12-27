package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.geo.Gcj02
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineDecoder
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.security.KeyService
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The official server's AMap tests, for the port that asks from the phone. */
class AmapClientTest {
    @get:Rule internal val provider = FakeProvider()

    private fun client(
        keys: FakeKeys = FakeKeys.all(),
        now: Instant = TEST_NOW,
        timeoutMillis: Long = 8_000L,
        pause: suspend (Long) -> Unit = {},
    ) = AmapClient(
        provider.http,
        keys,
        AmapOptions(baseUrl = provider.url, timeoutMillis = timeoutMillis, startsPerSecond = 1_000, now = { now }, pause = pause),
    )

    @Test
    fun `conversion asks in batches of forty without a signature`() = runBlocking {
        provider.answer = ::amapConversion
        val places = syntheticPlaces(41)

        assertEquals(places, client().convert(places))

        val asked = provider.urls(CONVERT)
        assertEquals(listOf(1, 40), asked.map { it.query("locations").orEmpty().split("|").size }.sorted())
        asked.forEach { url ->
            assertEquals(TEST_KEY_FOR_AMAP, url.query("key"))
            assertEquals("gps", url.query("coordsys"))
            assertEquals("json", url.query("output"))
            assertNull(url.query("sig"))
        }
    }

    @Test
    fun `places are sent with six decimals and without a negative zero`() = runBlocking {
        provider.answer = ::amapConversion
        client().convert(listOf(GeoPoint(30.12345644, 110.12345678), GeoPoint(0.0, -0.0)))
        assertEquals("110.123457,30.123456|0,0", provider.urls(CONVERT).single().query("locations"))
    }

    @Test
    fun `a driving route has one call and one leg for each stretch and is drawn in WGS-84`() = runBlocking {
        provider.answer = { request -> amapConversionOr(request) { amapRoad() } }
        val places = syntheticPlaces(3)

        val route = client().route(RouteQuery(TravelMode.DRIVE, places))

        val asked = provider.urls("/v5/direction/driving")
        assertEquals(
            places.zipWithNext { from, to -> from.amapPair() to to.amapPair() }.toSet(),
            asked.map { it.query("origin") to it.query("destination") }.toSet(),
        )
        asked.forEach { url ->
            assertEquals("cost,polyline,navi", url.query("show_fields"))
            assertEquals("0", url.query("strategy"))
            assertNull(url.query("waypoints"))
        }
        assertEquals(2, route.legs.size)
        assertEquals("DRIVE", route.legs.first().steps.single().travelMode)
        val drawn = PolylineDecoder.decode(requireNotNull(route.legs.first().encodedPolyline), 5)
        listOf(GeoPoint(30.0, 110.0), GeoPoint(30.001, 110.001)).zip(drawn).forEach { (amap, shown) ->
            assertTrue(TourOptimizer.haversineMeters(Gcj02.toWgs84(amap), shown) < 1.5)
        }
        assertEquals(route.legs.first().encodedPolyline, route.legs.first().steps.single().encodedPolyline)
    }

    @Test
    fun `a step takes its maneuver from the navigation part of a v5 answer`() = runBlocking {
        provider.answer = { request ->
            amapConversionOr(request) { amapRoad(stepExtra = ""","navi":{"action":"左转","assistant_action":""}""") }
        }
        val step = client().route(RouteQuery(TravelMode.DRIVE, syntheticPlaces(2))).legs.single().steps.single()
        assertEquals("左转", step.maneuver)
        assertEquals("Continue", step.instruction)
    }

    @Test
    fun `walking and cycling ask their own endpoints`() = runBlocking {
        for ((mode, path) in listOf(TravelMode.WALK to "walking", TravelMode.BIKE to "bicycling")) {
            provider.answer = { request -> amapConversionOr(request) { if (mode == TravelMode.BIKE) amapBicycle() else amapRoad() } }
            val route = client().route(RouteQuery(mode, syntheticPlaces(3)))
            assertEquals(2, provider.urls("/v5/direction/$path").size)
            assertEquals(2_000.0, route.distanceMeters, 0.0)
            assertEquals(200.0, route.durationSeconds, 0.0)
            assertNull(provider.urls("/v5/direction/$path").first().query("strategy"))
        }
    }

    @Test
    fun `public transport looks up each city once and asks in Chinese time`() = runBlocking {
        provider.answer = ::amapTransitAnswers
        val places = syntheticPlaces(2)
        val client = client()
        val query = RouteQuery(
            TravelMode.TRANSIT,
            places,
            departureTime = "2026-08-09T00:30:00Z",
            routingPreference = TransitRoutingPreference.LESS_WALKING,
        )

        val route = client.route(query)
        client.route(query)

        assertEquals("a city is remembered", 2, provider.urls(GEOCODE).size)
        assertEquals(places.map { Gcj02.fromWgs84(it).amapPair() }.toSet(), provider.urls(GEOCODE).map { it.query("location") }.toSet())
        val asked = provider.urls(TRANSIT).first()
        assertEquals(listOf("010", "010"), listOf(asked.query("city1"), asked.query("city2")))
        assertEquals("trains have their stops only with it", "all", asked.query("extensions"))
        assertEquals("2026-08-09" to "08:30", asked.query("date") to asked.query("time"))
        assertEquals("3", asked.query("strategy"))
        assertEquals(listOf("WALK", "TRANSIT", "DRIVE"), route.legs.single().steps.map { it.travelMode })
        assertEquals(
            BackendTransitDetails(
                departureStop = "Synthetic Start",
                arrivalStop = "Synthetic End",
                lineName = "Synthetic Line",
                vehicleType = "BUS",
            ),
            route.legs.single().steps[1].transit,
        )
        assertEquals(600.0, route.durationSeconds, 0.0)
        assertTrue(route.legs.single().steps.all { it.encodedPolyline != null })
    }

    @Test
    fun `leaving now uses the phone's clock and a city without a code uses its area`() = runBlocking {
        provider.answer = { request ->
            if (request.requestUrl?.encodedPath == GEOCODE) {
                amap(""""regeocode":{"addressComponent":{"citycode":[],"adcode":"110000"}}""")
            } else {
                amapTransitAnswers(request)
            }
        }
        client(now = Instant.parse("2026-08-09T16:05:00Z")).route(RouteQuery(TravelMode.TRANSIT, syntheticPlaces(2)))
        val asked = provider.urls(TRANSIT).single()
        assertEquals("2026-08-10" to "00:05", asked.query("date") to asked.query("time"))
        assertEquals("110000", asked.query("city1"))
    }

    @Test
    fun `an arrival time or a choice of transport is refused before anything is sent`() {
        val places = syntheticPlaces(2)
        val refused = listOf(
            RouteQuery(TravelMode.TRANSIT, places, arrivalTime = "2026-08-09T00:30:00Z"),
            RouteQuery(TravelMode.TRANSIT, places, travelModes = listOf(TransitTravelMode.BUS)),
        )
        refused.forEach { query ->
            assertThrows(ApiException.InvalidArgument::class.java) { runBlocking { client().route(query) } }
        }
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `a trip that is walked all the way is not a ride`() {
        provider.answer = { request ->
            if (request.requestUrl?.encodedPath == TRANSIT) {
                amap(
                    """"route":{"transits":[{"distance":"100","cost":{"duration":"90"},"segments":[{"walking":{"steps":[
                    {"distance":"100","polyline":{"polyline":"110,30;110.001,30.001"}}]},"bus":{"buslines":[]}}]}]}""",
                )
            } else {
                amapTransitAnswers(request)
            }
        }
        assertThrows(ApiException.NoRoute::class.java) {
            runBlocking { client().route(RouteQuery(TravelMode.TRANSIT, syntheticPlaces(2))) }
        }
    }

    @Test
    fun `a call refused for its haste is made once more after a pause`() = runBlocking {
        for (code in listOf("10019", "10020", "10021")) {
            val calls = AtomicInteger()
            val pauses = CopyOnWriteArrayList<Long>()
            provider.answer = { request ->
                if (calls.incrementAndGet() == 1) amapRefusal(code) else amapConversionOr(request) { amapRoad() }
            }
            client(pause = { pauses += it }).route(RouteQuery(TravelMode.WALK, syntheticPlaces(2)))
            assertEquals(3, calls.get())
            assertEquals(listOf(1_100L), pauses.toList())
        }
    }

    @Test
    fun `a call refused twice or for another reason is not repeated`() {
        for ((code, expected) in listOf("10020" to 2, "10004" to 1, "10044" to 1, "20800" to 1, "10001" to 1)) {
            val calls = AtomicInteger()
            provider.answer = { calls.incrementAndGet(); amapRefusal(code) }
            assertThrows(ApiException::class.java) {
                runBlocking { client().route(RouteQuery(TravelMode.WALK, syntheticPlaces(2))) }
            }
            assertEquals(code, expected, calls.get())
        }
    }

    @Test
    fun `each refusal says what can be done about it and nothing AMap wrote`() {
        val kinds = mapOf(
            "10003" to ApiException.QuotaExhausted::class, "10044" to ApiException.QuotaExhausted::class,
            "40003" to ApiException.QuotaExhausted::class, "10014" to ApiException.RateLimited::class,
            "10020" to ApiException.RateLimited::class, "20800" to ApiException.NoRoute::class,
            "20803" to ApiException.NoRoute::class, "10010" to ApiException.UpstreamUnavailable::class,
        )
        kinds.forEach { (code, kind) ->
            val failure = refusal(code)
            assertEquals(code, kind, failure::class)
            assertFalse(failure.toString().contains("secret"))
        }
        assertEquals(MapProvider.AMAP, (refusal("10044") as ApiException.QuotaExhausted).provider)
    }

    @Test
    fun `a refused key says which setting is wrong and never shows the key`() {
        val problems = mapOf(
            "10001" to KeyProblem.INVALID, "10002" to KeyProblem.NOT_ENABLED, "10005" to KeyProblem.RESTRICTED,
            "10007" to KeyProblem.SIGNATURE, "10009" to KeyProblem.WRONG_KIND,
        )
        problems.forEach { (code, problem) ->
            val failure = refusal(code) as ApiException.KeyRejected
            assertEquals(KeyService.AMAP to problem, failure.service to failure.problem)
            assertFalse(failure.stackTraceToString().contains(TEST_KEY_FOR_AMAP))
        }
    }

    @Test
    fun `without a key nothing is sent`() {
        val failure = assertThrows(ApiException.KeyMissing::class.java) {
            runBlocking { client(keys = FakeKeys()).route(RouteQuery(TravelMode.DRIVE, syntheticPlaces(2))) }
        }
        assertEquals(KeyService.AMAP, failure.service)
        assertTrue(provider.requests.isEmpty())
    }

    @Test
    fun `a broken answer, a server failure and a late answer are failures of the service`() {
        val broken = listOf(
            json("{}"), json("[]"), amap(""""locations":"somewhere""""), amap(""""locations":"110,30;110,30;110,30""""),
            MockResponse().setResponseCode(503),
        )
        broken.forEach { response ->
            provider.answer = { response }
            assertThrows(ApiException.UpstreamUnavailable::class.java) { runBlocking { client().convert(syntheticPlaces(2)) } }
        }
        provider.answer = { request -> amapConversion(request).setBodyDelay(5, TimeUnit.SECONDS) }
        assertThrows(ApiException.Network::class.java) {
            runBlocking { client(timeoutMillis = 100).convert(syntheticPlaces(2)) }
        }
    }

    @Test
    fun `a redirect is not followed, so the key goes to nobody else`() {
        FakeProvider().let { other ->
            provider.answer = { MockResponse().setResponseCode(302).setHeader("Location", "https://example.invalid/v3?key=x") }
            assertThrows(ApiException.UpstreamUnavailable::class.java) { runBlocking { client().convert(syntheticPlaces(1)) } }
            assertTrue(other.requests.isEmpty())
        }
        assertEquals(1, provider.requests.size)
    }

    private fun refusal(code: String): ApiException {
        provider.answer = { amapRefusal(code) }
        return assertThrows(ApiException::class.java) { runBlocking { client().convert(syntheticPlaces(1)) } }
    }

    @Test
    fun `the kind of a ride is told as far as AMap says it`() = runBlocking {
        val kinds = listOf(
            "地铁线路" to "SUBWAY", "轻轨线路" to "LIGHT_RAIL", "磁悬浮列车" to "LIGHT_RAIL", "有轨电车" to "TRAM",
            "无轨电车" to "BUS", "普通公交线路" to "BUS",
        )
        kinds.forEach { (type, vehicle) ->
            provider.answer = { amapTransitAnswers(it, type) }
            val route = client().route(RouteQuery(TravelMode.TRANSIT, syntheticPlaces(2)))
            assertEquals(type, vehicle, route.legs.single().steps[1].transit?.vehicleType)
        }
    }

    @Test
    fun `within a city the older interface tells what is wrong on the lines, and nobody waits long for it`() = runBlocking {
        val closed = """"route":{"transits":[{"emergency":{"linetype":"1","ldescription":"Line closed","busname":"Synthetic Line"}}]}"""
        fun answering(notices: () -> MockResponse): (RecordedRequest) -> MockResponse =
            { request -> if (request.requestUrl?.encodedPath == LINE_NOTICES) notices() else amapTransitAnswers(request) }
        suspend fun notices() = client().route(RouteQuery(TravelMode.TRANSIT, syntheticPlaces(2))).legs.single().steps[1].transit?.notices

        provider.answer = answering { amap(closed) }
        assertEquals(listOf("Line closed"), notices()?.map { it.title })
        val asked = provider.urls(LINE_NOTICES).single()
        assertEquals(listOf("010", "010", "all"), listOf(asked.query("city"), asked.query("cityd"), asked.query("extensions")))

        provider.answer = answering { MockResponse().setResponseCode(503) }
        assertEquals("a refusal costs no route", emptyList<Any>(), notices())
        provider.answer = answering { amap(closed).setHeadersDelay(3, TimeUnit.SECONDS) }
        assertEquals("nor does silence", emptyList<Any>(), notices())
    }

    @Test
    fun `between two cities nobody asks the older interface`() = runBlocking {
        val cities = AtomicInteger()
        provider.answer = { request ->
            if (request.requestUrl?.encodedPath == GEOCODE) {
                amap(""""regeocode":{"addressComponent":{"citycode":"01${cities.getAndIncrement()}","adcode":"110000"}}""")
            } else {
                amapTransitAnswers(request)
            }
        }
        client().route(RouteQuery(TravelMode.TRANSIT, syntheticPlaces(2)))
        assertEquals(1 to 0, provider.urls(TRANSIT).size to provider.urls(LINE_NOTICES).size)
    }

    private fun amapTransitAnswers(request: RecordedRequest, type: String = "普通公交线路"): MockResponse = when (request.requestUrl?.encodedPath) {
        CONVERT -> amapConversion(request)
        GEOCODE -> amap(""""regeocode":{"addressComponent":{"citycode":"010","adcode":"110000"}}""")
        else -> amap(
            """"route":{"transits":[{"distance":"1000","cost":{"duration":"600"},"segments":[{
            "walking":{"steps":[{"instruction":"Walk","distance":"100","polyline":{"polyline":"110,30;110.0001,30.0001"}}]},
            "bus":{"buslines":[{"name":"Synthetic Line","type":"$type","distance":"900","cost":{"duration":"480"},
            "polyline":{"polyline":"110.0001,30.0001;110.001,30.001"},"departure_stop":{"name":"Synthetic Start"},
            "arrival_stop":{"name":"Synthetic End"}}]},
            "taxi":{"distance":"50","duration":"30","polyline":"110.001,30.001;110.0011,30.0011"}}]}]}""",
        )
    }

    private companion object {
        const val CONVERT = "/v3/assistant/coordinate/convert"
        const val GEOCODE = "/v3/geocode/regeo"
        const val TRANSIT = "/v5/direction/transit/integrated"
        const val LINE_NOTICES = "/v3/direction/transit/integrated"
    }
}

internal fun amap(fields: String): MockResponse = json("""{"status":"1","info":"OK","infocode":"10000",$fields}""")

internal fun amapRefusal(code: String): MockResponse = json("""{"status":"0","infocode":"$code","info":"secret explanation"}""")

/** Answers with the places themselves, which no local conversion would give. */
internal fun amapConversion(request: RecordedRequest): MockResponse =
    amap(""""locations":"${requireNotNull(request.requestUrl).locations().joinToString(";")}"""")

private fun HttpUrl.locations(): List<String> = queryParameter("locations").orEmpty().split("|")

internal fun amapConversionOr(request: RecordedRequest, otherwise: () -> MockResponse): MockResponse =
    if (request.requestUrl?.encodedPath == "/v3/assistant/coordinate/convert") amapConversion(request) else otherwise()

internal fun amapRoad(stepExtra: String = ""): MockResponse = amap(
    """"route":{"paths":[{"distance":"1000","cost":{"duration":"100"},"steps":[{"instruction":"Continue",
    "step_distance":"1000","cost":{"duration":"100"},"polyline":"110,30;110.001,30.001"$stepExtra}]}]}""",
)

internal fun amapBicycle(): MockResponse = amap(
    """"route":{"paths":[{"distance":"1000","duration":"100","steps":[{"instruction":"Continue",
    "step_distance":"1000","cost":{"duration":"100"},"polyline":"110,30;110.001,30.001"}]}]}""",
)
