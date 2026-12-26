package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineDecoder
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The official server's Transitous tests, for the port that asks from the phone. */
class TransitousClientTest {
    @get:Rule internal val provider = FakeProvider()

    private var now = TEST_NOW
    private val usage = ProviderUsageMeter(MemoryUsageStore()) { now }

    private fun route(query: RouteQuery = query()) = runBlocking {
        TransitousClient(
            provider.http,
            usage,
            TransitousOptions(planUrl = provider.url.newBuilder().addPathSegments("api/v6/plan").build(), startsPerSecond = 1_000, now = { now }),
        ).route(query)
    }

    private fun query(
        locations: List<GeoPoint> = listOf(ORIGIN, DESTINATION),
        departureTime: String? = null,
        arrivalTime: String? = null,
        preference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
        modes: List<TransitTravelMode> = emptyList(),
    ) = RouteQuery(TravelMode.TRANSIT, locations, departureTime, arrivalTime, preference, modes)

    /** Answers each question with the next of [answers] and fails the test on one too many. */
    private fun script(vararg answers: MockResponse) {
        provider.requests.clear()
        provider.answer = { answers.getOrElse(provider.requests.size - 1) { error("an extra question") } }
    }

    private val asked get() = provider.requests.map { requireNotNull(it.requestUrl) }

    @Test
    fun `a question carries places, time, kinds of transport and who is asking`() {
        script(plan(ride()), plan(ride()))
        route()
        route(query(arrivalTime = "2026-12-15T03:00:00Z", modes = listOf(TransitTravelMode.TRAIN, TransitTravelMode.BUS)))

        val (first, second) = asked
        assertEquals("10.001000,40.001000", first.query("fromPlace"))
        assertEquals("10.051000,40.052000", first.query("toPlace"))
        assertEquals("2026-12-15T01:00:00Z", first.query("time"))
        assertNull(first.query("arriveBy"))
        assertNull(first.query("transitModes"))
        assertEquals(TEST_USER_AGENT, provider.requests.first().getHeader("User-Agent"))
        assertEquals("2026-12-15T03:00:00Z", second.query("time"))
        assertEquals("true", second.query("arriveBy"))
        assertEquals(setOf("BUS", "COACH", "RAIL"), second.query("transitModes").orEmpty().split(",").toSet())
    }

    @Test
    fun `a time with microseconds and an offset is sent as whole UTC seconds`() {
        script(plan(ride()), plan(ride()))
        route(query(departureTime = "2026-12-15T10:00:12.123456+09:00"))
        route(query(arrivalTime = "2026-12-15T13:00:59.999999+09:00"))
        assertEquals(listOf("2026-12-15T01:00:12Z", "2026-12-15T04:00:59Z"), asked.map { it.query("time") })
    }

    @Test
    fun `an itinerary becomes walks and rides with shapes at the app's precision`() {
        script(plan(ride()))

        val route = route()

        assertEquals(1_500.0, route.durationSeconds, 0.0)
        val steps = route.legs.single().steps
        assertEquals(listOf("WALK", "TRANSIT", "WALK"), steps.map { it.travelMode })
        assertEquals("步行至Synthetic Stop A", steps[0].instruction)
        assertNull("the last walk ends at the destination, not at a stop", steps[2].instruction)
        assertEquals(
            BackendTransitDetails(
                departureStop = "Synthetic Stop A", arrivalStop = "Synthetic Stop B",
                departureTime = "2026-12-15T01:05:00Z", arrivalTime = "2026-12-15T01:25:00Z",
                departureTimeZone = "Asia/Tokyo", arrivalTimeZone = "Asia/Tokyo",
                lineName = "Synthetic Line", lineShortName = "SL", lineColor = "0072BC", lineTextColor = "FFFFFF", headsign = "Synthetic Terminus",
                vehicleName = "Synthetic Railway", vehicleType = "RAIL", stopCount = 3,
            ),
            steps[1].transit,
        )
        assertTrue("a ride without a length uses its shape's", steps[1].distanceMeters > 6_000)
        val shape = PolylineDecoder.decode(requireNotNull(route.encodedPolyline), 5)
        assertEquals(ORIGIN to DESTINATION, shape.first() to shape.last())
        assertEquals(listOf(STOP_A, STOP_B), PolylineDecoder.decode(requireNotNull(steps[1].encodedPolyline), 5))
    }

    @Test
    fun `a ride whose shape it could not cover in its time is drawn and measured stop to stop`() {
        // Modelled on a two-minute hop between neighbouring stations about 800 m apart that came with a 13.7 km loop.
        script(plan(rideAlong(listOf(HOP_FROM, HOP_TO), LOOP, 120)))
        val hop = route()
        val hopRide = hop.legs.single().steps.single()
        assertEquals(listOf(HOP_FROM, HOP_TO), PolylineDecoder.decode(requireNotNull(hopRide.encodedPolyline), 5))
        assertEquals(listOf(HOP_FROM, HOP_TO), PolylineDecoder.decode(requireNotNull(hop.encodedPolyline), 5))
        assertEquals(801.0, hopRide.distanceMeters, 0.0)
        assertEquals(801.0, hop.distanceMeters, 0.0)

        // Stops in between are joined in their order: 2.9 times as long as they are, at 100 km/h.
        script(plan(rideAlong(LINE_STOPS, LINE_DETOUR, 420)))
        val lineRide = route().legs.single().steps.single()
        assertEquals(LINE_STOPS, PolylineDecoder.decode(requireNotNull(lineRide.encodedPolyline), 5))
        assertEquals(4_003.0, lineRide.distanceMeters, 0.0)
        assertEquals(4, lineRide.transit?.stopCount)
    }

    @Test
    fun `a long shape the ride can cover in its time, or cannot be checked, is kept`() {
        val loop = rideAlong(listOf(HOP_FROM, HOP_TO), LOOP, 120)
        val curve = rideAlong(listOf(CURVE_FROM, CURVE_TO), CURVE, 240)
        val walk = """{"mode":"WALK","duration":120,"from":${place("START", "NORMAL", at(HOP_FROM))},
            "to":${place("Synthetic Stop 0", "TRANSIT", at(HOP_TO))},"legGeometry":${shape(*LOOP.toTypedArray())}}"""
        val kept = listOf(
            // Switchbacks up a hill: 3.7 times as long as its stops, at 22 km/h.
            Triple(rideAlong(listOf(HILL_FOOT, HILL_TOP), SWITCHBACKS, 600), SWITCHBACKS, 3_655.0),
            // A fast train round a curve: 1.4 times as long as its stops, at 70 km/h.
            Triple(curve, CURVE, 4_679.0),
            // Loops with nothing to measure them against: a stop without a place, stops in between that are no list.
            Triple(rideAlong(listOf(HOP_FROM, HOP_TO), LOOP, 120, placeless = true), LOOP, 14_225.0),
            Triple(loop.replace(""""intermediateStops":[]""", """"intermediateStops":"none""""), LOOP, 14_225.0),
            // A walk is never a ride, however fast its shape would be.
            Triple(curve.replace(""""legs":[""", """"legs":[$walk,"""), LOOP, 14_225.0),
        )
        kept.forEach { (itinerary, shape, meters) ->
            script(plan(itinerary))
            val ride = route().legs.single().steps.first()
            assertEquals(shape, PolylineDecoder.decode(requireNotNull(ride.encodedPolyline), 5))
            assertEquals(meters, ride.distanceMeters, 0.0)
        }
    }

    @Test
    fun `a walk all the way and a cancelled ride are never given as a ride`() {
        for (useless in listOf(plan(WALK_ONLY), plan(ride(cancelled = true)), plan())) {
            script(useless, useless)
            assertThrows(ApiException.NoRoute::class.java) { route() }
        }
    }

    @Test
    fun `without a ride the same question is asked once more with longer walks`() {
        script(plan(WALK_ONLY), plan(ride()))
        route(query(arrivalTime = "2026-12-15T03:00:00Z", modes = listOf(TransitTravelMode.TRAIN)))

        val (first, second) = asked
        assertNull(first.query("maxPreTransitTime"))
        assertEquals("2400" to "2400", second.query("maxPreTransitTime") to second.query("maxPostTransitTime"))
        assertEquals(
            first,
            second.newBuilder().removeAllQueryParameters("maxPreTransitTime").removeAllQueryParameters("maxPostTransitTime").build(),
        )
        assertEquals(2, usage.used(UsageCounter.TRANSITOUS))
    }

    @Test
    fun `a ride found at once and places next to each other are asked for once`() {
        script(plan(ride()))
        route()
        script(plan())
        assertThrows(ApiException.NoRoute::class.java) { route(query(locations = listOf(ORIGIN, STOP_A))) }
        assertEquals(1, asked.size)
    }

    @Test
    fun `the second question never turns no ride into an error`() {
        script(plan(), MockResponse().setResponseCode(429))
        assertThrows(ApiException.NoRoute::class.java) { route() }
        assertEquals(2, asked.size)

        usage.reserve(UsageCounter.TRANSITOUS, UsageCounter.TRANSITOUS.limit - usage.used(UsageCounter.TRANSITOUS) - 1)
        script(plan())
        assertThrows(ApiException.NoRoute::class.java) { route() }
        assertEquals("the second question needs a count of its own", 1, asked.size)
    }

    @Test
    fun `preferences choose between few changes, little walking and an early arrival`() {
        val fast = ride(transfers = 2, walkSeconds = 600, end = "2026-12-15T01:30:00Z")
        val direct = ride(transfers = 0, walkSeconds = 900, end = "2026-12-15T01:50:00Z")
        val easy = ride(transfers = 1, walkSeconds = 60, end = "2026-12-15T01:40:00Z")
        val expected = mapOf(
            TransitRoutingPreference.RECOMMENDED to 1_800.0,
            TransitRoutingPreference.FEWER_TRANSFERS to 3_000.0,
            TransitRoutingPreference.LESS_WALKING to 2_400.0,
        )
        expected.forEach { (preference, seconds) ->
            script(plan(direct, easy, fast))
            assertEquals(seconds, route(query(preference = preference)).durationSeconds, 0.0)
        }
    }

    @Test
    fun `with a time to arrive the latest departure wins`() {
        script(
            plan(
                ride(start = "2026-12-15T00:30:00Z", end = "2026-12-15T01:20:00Z"),
                ride(start = "2026-12-15T00:50:00Z", end = "2026-12-15T01:25:00Z"),
            ),
        )
        assertEquals(2_100.0, route(query(arrivalTime = "2026-12-15T01:30:00Z")).durationSeconds, 0.0)
    }

    @Test
    fun `failures of the service are told apart from a missing route`() {
        script(MockResponse().setResponseCode(429))
        assertThrows(ApiException.RateLimited::class.java) { route() }
        val broken = listOf(
            MockResponse().setResponseCode(500),
            json("""{"itineraries":"nope"}"""),
            plan(ride().replace("\"precision\":6", "\"precision\":60")),
            plan(ride().replace(shape(STOP_A, STOP_B), """{"points":"_p~iF~ps|U_","precision":6}""")),
        )
        broken.forEach { answer ->
            script(answer)
            assertThrows(ApiException.UpstreamUnavailable::class.java) { route() }
            assertEquals(1, asked.size)
        }
    }

    @Test
    fun `the day's limit stops questions until the next day`() {
        usage.reserve(UsageCounter.TRANSITOUS, UsageCounter.TRANSITOUS.limit)
        script(plan(ride()))
        assertThrows(ApiException.QuotaExhausted::class.java) { route() }
        assertTrue(asked.isEmpty())
        now = Instant.parse("2026-12-16T00:00:01Z")
        route()
        assertEquals(1, asked.size)
    }

    private companion object {
        val ORIGIN = GeoPoint(10.001, 40.001)
        val STOP_A = GeoPoint(10.002, 40.002)
        val STOP_B = GeoPoint(10.05, 40.05)
        val DESTINATION = GeoPoint(10.051, 40.052)

        // Rides measured against their stops joined in order.
        val HOP_FROM = GeoPoint(10.1, 40.1)
        val HOP_TO = GeoPoint(10.1072, 40.1)
        val LOOP = listOf(HOP_FROM, GeoPoint(10.08, 40.1), GeoPoint(10.08, 40.128), GeoPoint(10.12, 40.128), GeoPoint(10.12, 40.1), HOP_TO)
        val LINE_STOPS = listOf(10.2, 10.209, 10.218, 10.227, 10.236).map { GeoPoint(it, 40.1) }
        val LINE_DETOUR = listOf(GeoPoint(10.2, 40.1), GeoPoint(10.2, 40.135), GeoPoint(10.236, 40.135), GeoPoint(10.236, 40.1))
        val HILL_FOOT = GeoPoint(10.3, 40.1)
        val HILL_TOP = GeoPoint(10.309, 40.1)
        val SWITCHBACKS = listOf(HILL_FOOT, GeoPoint(10.303, 40.108), GeoPoint(10.306, 40.092), HILL_TOP)
        val CURVE_FROM = GeoPoint(10.4, 40.1)
        val CURVE_TO = GeoPoint(10.43, 40.1)
        val CURVE = listOf(CURVE_FROM, GeoPoint(10.415, 40.115), CURVE_TO)
        val WALK_ONLY = """{"duration":3600,"startTime":"2026-12-15T01:00:00Z","endTime":"2026-12-15T02:00:00Z","transfers":0,
            "legs":[{"mode":"WALK","duration":3600,"distance":6000,"from":${place("START", "NORMAL")},
            "to":${place("END", "NORMAL")},"legGeometry":${shape(ORIGIN, DESTINATION)}}]}"""

        fun plan(vararg itineraries: String) = json("""{"direct":[],"itineraries":[${itineraries.joinToString(",")}]}""")

        fun place(name: String, kind: String, extra: String = "") =
            """{"name":"$name","tz":"Asia/Tokyo","vertexType":"$kind"$extra}"""

        fun shape(vararg points: GeoPoint): String {
            val encoded = PolylineEncoder.encode(points.toList(), 6).replace("\\", "\\\\")
            return """{"points":"$encoded","precision":6}"""
        }

        /** The fields that give a place its position. */
        fun at(point: GeoPoint) = ""","lat":${point.latitude},"lon":${point.longitude}"""

        /** One ride along [stops] in [seconds], shaped as [path]; a [placeless] arrival stop has no lat and lon. */
        fun rideAlong(stops: List<GeoPoint>, path: List<GeoPoint>, seconds: Int, placeless: Boolean = false): String {
            val places = stops.mapIndexed { index, stop -> place("Synthetic Stop $index", "TRANSIT", at(stop)) }
            val arrival = if (placeless) place("Synthetic Stop ${stops.lastIndex}", "TRANSIT") else places.last()
            val start = "2026-12-15T01:00:00Z"
            val end = Instant.parse(start).plusSeconds(seconds.toLong())
            return """{"duration":$seconds,"startTime":"$start","endTime":"$end","transfers":0,"legs":[
                {"mode":"REGIONAL_RAIL","duration":$seconds,"from":${places.first()},"to":$arrival,
                "intermediateStops":[${places.drop(1).dropLast(1).joinToString(",")}],"routeShortName":"SL",
                "legGeometry":${shape(*path.toTypedArray())}}]}"""
        }

        fun ride(
            transfers: Int = 0,
            walkSeconds: Int = 300,
            start: String = "2026-12-15T01:00:00Z",
            end: String = "2026-12-15T01:25:00Z",
            cancelled: Boolean = false,
        ): String {
            val seconds = Duration.between(Instant.parse(start), Instant.parse(end)).seconds
            return """{"duration":$seconds,"startTime":"$start","endTime":"$end","transfers":$transfers,"legs":[
                {"mode":"WALK","duration":$walkSeconds,"distance":150.5,"from":${place("START", "NORMAL")},
                "to":${place("Synthetic Stop A", "TRANSIT")},"legGeometry":${shape(ORIGIN, STOP_A)}},
                {"mode":"REGIONAL_RAIL","duration":1200,"cancelled":$cancelled,
                "from":${place("Synthetic Stop A", "TRANSIT", ""","departure":"2026-12-15T01:05:00Z"""")},
                "to":${place("Synthetic Stop B", "TRANSIT", ""","arrival":"2026-12-15T01:25:00Z"""")},
                "routeLongName":"Synthetic Line","routeShortName":"SL","routeColor":"0072BC","routeTextColor":"FFFFFF","headsign":"Synthetic Terminus",
                "agencyName":"Synthetic Railway","intermediateStops":[{},{}],"legGeometry":${shape(STOP_A, STOP_B)}},
                {"mode":"WALK","duration":60,"distance":120,"from":${place("Synthetic Stop B", "TRANSIT")},
                "to":${place("END", "NORMAL")},"legGeometry":${shape(STOP_B, DESTINATION)}}]}"""
        }
    }
}
