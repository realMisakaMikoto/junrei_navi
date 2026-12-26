package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.backend.BackendMatrixElement
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The official server's Google tests, for the port that asks from the phone. */
class GoogleRoutesClientTest {
    @get:Rule internal val provider = FakeProvider()

    private val usage = ProviderUsageMeter(MemoryUsageStore()) { TEST_NOW }
    private val places = listOf(GeoPoint(35.6812, 139.7671), GeoPoint(35.7142, 139.7774))

    private fun client(keys: FakeKeys = FakeKeys.all()) =
        GoogleRoutesClient(provider.http, keys, usage, GoogleOptions(baseUrl = provider.url))

    private fun sentBody(): JsonObject = Json.parseToJsonElement(provider.requests.last().body.clone().readUtf8()).jsonObject

    private fun JsonObject.text(name: String): String = getValue(name).toString().trim('"')

    @Test
    fun `the matrix is asked with the key in a header and the cheapest fields`() = runBlocking {
        provider.answer = {
            json(
                """[{"originIndex":0,"destinationIndex":0,"condition":"ROUTE_EXISTS","duration":"0s"},
                {"originIndex":0,"destinationIndex":1,"condition":"ROUTE_EXISTS","distanceMeters":1234,"duration":"456.5s"},
                {"originIndex":1,"destinationIndex":0,"condition":"ROUTE_NOT_FOUND"}]""",
            )
        }

        val elements = client().matrix(TravelMode.DRIVE, places)

        val request = provider.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/distanceMatrix/v2:computeRouteMatrix", request.path)
        assertEquals(TEST_GOOGLE_KEY, request.getHeader("X-Goog-Api-Key"))
        assertEquals(
            "originIndex,destinationIndex,status,condition,distanceMeters,duration",
            request.getHeader("X-Goog-FieldMask"),
        )
        assertEquals(TEST_USER_AGENT, request.getHeader("User-Agent"))
        val body = sentBody()
        assertEquals("DRIVE", body.text("travelMode"))
        assertEquals("TRAFFIC_UNAWARE", body.text("routingPreference"))
        assertEquals(2, body.getValue("origins").jsonArray.size)
        assertEquals(2, body.getValue("destinations").jsonArray.size)
        assertEquals(
            listOf(
                BackendMatrixElement(0, 0, "OK", 0.0, 0.0),
                BackendMatrixElement(0, 1, "OK", 1_234.0, 456.5),
                BackendMatrixElement(1, 0, "UNREACHABLE"),
            ),
            elements,
        )
        assertEquals("every pair counts", 4, usage.used(UsageCounter.GOOGLE_MATRIX))
    }

    @Test
    fun `a ride keeps its line, stops and local time zones`() = runBlocking {
        provider.answer = { json(TRANSIT_ANSWER) }

        val route = client().route(RouteQuery(TravelMode.TRANSIT, places, departureTime = "2026-07-30T01:00:00Z"))

        val mask = provider.requests.single().getHeader("X-Goog-FieldMask").orEmpty().split(",")
        assertEquals("/directions/v2:computeRoutes", provider.requests.single().path)
        assertTrue("routes.legs.steps.transitDetails.localizedValues.departureTime.timeZone" in mask)
        assertTrue("routes.legs.steps.transitDetails.transitLine.vehicle.name.text" in mask)
        assertFalse(mask.any { it.contains("localizedValues.departureTime.time.text") })
        val body = sentBody()
        assertFalse("intermediates" in body)
        assertFalse("transitPreferences" in body)
        assertEquals("2026-07-30T01:00:00Z", body.text("departureTime"))
        assertEquals("route-polyline", route.encodedPolyline)
        assertEquals(
            BackendTransitDetails(
                departureStop = "Tokyo", arrivalStop = "Ueno",
                departureTime = "2026-07-30T01:00:00Z", arrivalTime = "2026-07-30T01:13:00Z",
                departureTimeZone = "Asia/Tokyo", arrivalTimeZone = "Asia/Tokyo",
                lineName = "Yamanote Line", lineShortName = "JY", lineColor = "#80C241", lineTextColor = "#000000", headsign = "Ueno",
                vehicleName = "Train", vehicleType = "HEAVY_RAIL", stopCount = 5,
            ),
            route.legs.single().steps.single().transit,
        )
        assertEquals(1, usage.used(UsageCounter.GOOGLE_ROUTES))
    }

    @Test
    fun `an arrival time and the choice of transport reach Google`() = runBlocking {
        provider.answer = { json("""{"routes":[{"legs":[{}]}]}""") }
        client().route(
            RouteQuery(
                TravelMode.TRANSIT,
                places,
                arrivalTime = "2026-07-30T02:00:00Z",
                routingPreference = TransitRoutingPreference.LESS_WALKING,
                travelModes = listOf(TransitTravelMode.BUS, TransitTravelMode.TRAIN),
            ),
        )
        val body = sentBody()
        assertEquals("2026-07-30T02:00:00Z", body.text("arrivalTime"))
        assertFalse("departureTime" in body)
        assertEquals(
            Json.parseToJsonElement("""{"routingPreference":"LESS_WALKING","allowedTravelModes":["BUS","TRAIN"]}"""),
            body["transitPreferences"],
        )
    }

    @Test
    fun `a drive with every zero left out is still a route`() = runBlocking {
        provider.answer = { json("""{"routes":[{"legs":[{"steps":[{"travelMode":"DRIVE"}]}]}]}""") }

        val route = client().route(RouteQuery(TravelMode.DRIVE, places + GeoPoint(35.8, 139.8)))

        val body = sentBody()
        assertEquals("TRAFFIC_UNAWARE", body.text("routingPreference"))
        assertEquals(1, body.getValue("intermediates").jsonArray.size)
        assertEquals(
            Json.parseToJsonElement("""{"avoidTolls":false,"avoidHighways":false,"avoidFerries":false}"""),
            body["routeModifiers"],
        )
        assertEquals(
            ProviderRoute(0.0, 0.0, null, listOf(BackendRouteLeg(0.0, 0.0, null, listOf(BackendRouteStep("DRIVE", 0.0, 0.0))))),
            route,
        )
    }

    @Test
    fun `no routes is no route, and an answer of another shape is a failure`() {
        for (empty in listOf("{}", """{"routes":[]}""")) {
            provider.answer = { json(empty) }
            assertThrows(empty, ApiException.NoRoute::class.java) { route() }
        }
        for (strange in listOf("""{"unexpected":true}""", "[]", """{"routes":[{"legs":[]}]}""")) {
            provider.answer = { json(strange) }
            assertThrows(strange, ApiException.UpstreamUnavailable::class.java) { route() }
        }
    }

    @Test
    fun `a refused key says which setting is wrong`() {
        val refusals = listOf(
            Triple(400, "API_KEY_INVALID", KeyProblem.INVALID),
            Triple(403, "SERVICE_DISABLED", KeyProblem.NOT_ENABLED),
            Triple(403, "API_KEY_SERVICE_BLOCKED", KeyProblem.NOT_ENABLED),
            Triple(403, "BILLING_DISABLED", KeyProblem.BILLING),
            Triple(403, "API_KEY_ANDROID_APP_BLOCKED", KeyProblem.RESTRICTED),
            Triple(403, "API_KEY_IP_ADDRESS_BLOCKED", KeyProblem.RESTRICTED),
            Triple(403, "SOMETHING_NEW", KeyProblem.INVALID),
        )
        refusals.forEach { (status, reason, problem) ->
            provider.answer = { json(errorBody(status, reason), status) }
            val failure = assertThrows(reason, ApiException.KeyRejected::class.java) { route() }
            assertEquals(reason, KeyService.GOOGLE to problem, failure.service to failure.problem)
            assertFalse(failure.stackTraceToString().contains(TEST_GOOGLE_KEY))
        }
    }

    @Test
    fun `other refusals are told apart from a wrong key`() {
        provider.answer = { json(errorBody(429, "RATE_LIMIT_EXCEEDED"), 429) }
        assertThrows(ApiException.RateLimited::class.java) { route() }
        provider.answer = { json("""{"error":{"message":"Quota exceeded for quota metric 'Requests' and limit 'Requests per day'"}}""", 429) }
        assertEquals(MapProvider.GOOGLE, assertThrows(ApiException.QuotaExhausted::class.java) { route() }.provider)
        for (status in listOf(400, 404, 500)) {
            provider.answer = { json(errorBody(status, "SECRET_DETAIL"), status) }
            val failure = assertThrows(ApiException.UpstreamUnavailable::class.java) { route() }
            assertFalse(failure.toString().contains("SECRET_DETAIL"))
        }
    }

    @Test
    fun `without a key nothing is sent or counted`() {
        val failure = assertThrows(ApiException.KeyMissing::class.java) {
            runBlocking { client(FakeKeys()).route(RouteQuery(TravelMode.WALK, places)) }
        }
        assertEquals(KeyService.GOOGLE, failure.service)
        assertTrue(provider.requests.isEmpty())
        assertEquals(0, usage.used(UsageCounter.GOOGLE_ROUTES))
    }

    @Test
    fun `nothing is sent once the month's amount is used up`() {
        usage.reserve(UsageCounter.GOOGLE_ROUTES, UsageCounter.GOOGLE_ROUTES.limit)
        assertThrows(ApiException.QuotaExhausted::class.java) { route() }
        assertTrue(provider.requests.isEmpty())
    }

    private fun route() = runBlocking { client().route(RouteQuery(TravelMode.WALK, places)) }

    private fun errorBody(status: Int, reason: String) =
        """{"error":{"code":$status,"message":"secret","details":[{"reason":"$reason"}]}}"""

    private companion object {
        const val TRANSIT_ANSWER = """{"routes":[{"distanceMeters":3210,"duration":"900s",
            "polyline":{"encodedPolyline":"route-polyline"},"legs":[{"distanceMeters":3210,"duration":"900s",
            "polyline":{"encodedPolyline":"leg-polyline"},"steps":[{"travelMode":"TRANSIT","distanceMeters":3000,
            "staticDuration":"800s","transitDetails":{"stopDetails":{"departureStop":{"name":"Tokyo"},
            "arrivalStop":{"name":"Ueno"},"departureTime":"2026-07-30T01:00:00Z","arrivalTime":"2026-07-30T01:13:00Z"},
            "localizedValues":{"departureTime":{"timeZone":"Asia/Tokyo"},"arrivalTime":{"timeZone":"Asia/Tokyo"}},
            "transitLine":{"name":"Yamanote Line","nameShort":"JY","color":"#80C241","textColor":"#000000","vehicle":{"name":{"text":"Train"},"type":"HEAVY_RAIL"}},
            "headsign":"Ueno","stopCount":5}}]}]}]}"""
    }
}
