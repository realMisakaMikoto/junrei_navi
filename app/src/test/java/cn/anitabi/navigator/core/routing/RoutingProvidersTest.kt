package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.model.NoticePresentation
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.backend.BackendApi
import cn.anitabi.navigator.data.network.backend.RoutesApi
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import cn.anitabi.navigator.ui.copy.RouteTextCopy
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RoutingProvidersTest {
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
            appVersion = "0.4.0",
            regionDataVersion = { "TEST_ONLY-v1" },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `road provider maps matrix unreachable elements and Google polyline`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"elements":[{"originIndex":0,"destinationIndex":0,"status":"OK","distanceMeters":0,"durationSeconds":0},{"originIndex":0,"destinationIndex":1,"status":"UNREACHABLE"},{"originIndex":1,"destinationIndex":0,"status":"OK","distanceMeters":1000,"durationSeconds":600},{"originIndex":1,"destinationIndex":1,"status":"OK","distanceMeters":0,"durationSeconds":0}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC_mqNvxq`@","steps":[{"travelMode":"WALK","distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC_mqNvxq`@","instruction":"直行","maneuver":"TURN_LEFT"}]}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        val provider = BackendRoadRoutingProvider(api)
        val points = listOf(GeoPoint(38.5, -120.2), GeoPoint(43.252, -126.453))

        val matrix = provider.matrix(TravelMode.WALK, points, RouteObjective.FASTEST)
        val route = provider.directions(TravelMode.WALK, points)

        assertNull(matrix.durations[0][1])
        assertEquals(600.0, matrix.durations[1][0])
        assertEquals(3, route.segments.single().geometry.size)
        assertEquals("直行", route.segments.single().steps.single().instruction)
        assertEquals("the turn comes along with its words", TurnKind.LEFT, route.segments.single().steps.single().turn)
    }

    @Test
    fun `a matrix from a window's start leaves the way back to it unknown`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"elements":[{"originIndex":0,"destinationIndex":1,"status":"OK","distanceMeters":1000,"durationSeconds":600},{"originIndex":1,"destinationIndex":1,"status":"OK","distanceMeters":0,"durationSeconds":0}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        val points = listOf(GeoPoint(38.5, -120.2), GeoPoint(43.252, -126.453))

        val matrix = BackendRoadRoutingProvider(api)
            .matrixFromStart(TravelMode.WALK, points, RouteObjective.FASTEST, RoutingProviderContext.GOOGLE)

        assertTrue(server.takeRequest().body.readUtf8().contains(""""firstIsOriginOnly":true"""))
        assertEquals(600.0, matrix.durations[0][1])
        assertNull(matrix.durations[1][0])
        assertEquals(0.0, matrix.durations[0][0])
        assertEquals(0.0, matrix.distances[1][1])
    }

    @Test
    fun `transit provider keeps Google line stop times and uses no invented platform`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":5200,"durationSeconds":1020,"legs":[{"distanceMeters":5200,"durationSeconds":1020,"steps":[{"travelMode":"WALK","distanceMeters":200,"durationSeconds":180,"encodedPolyline":"_p~iF~ps|U_ulLnnqC"},{"travelMode":"TRANSIT","distanceMeters":4800,"durationSeconds":720,"encodedPolyline":"_ulLnnqC_mqNvxq`@","transit":{"departureStop":"Tokyo","arrivalStop":"Ueno","departureTime":"2026-07-29T00:03:00Z","arrivalTime":"2026-07-29T00:15:00Z","departureTimeZone":"Asia/Tokyo","arrivalTimeZone":"Asia/Tokyo","lineShortName":"JY","headsign":"Ueno","vehicleType":"HEAVY_RAIL","stopCount":3}},{"travelMode":"WALK","distanceMeters":200,"durationSeconds":120}]}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        val journey = BackendTransitJourneyProvider(api).journey(
            from = GeoPoint(38.5, -120.2),
            to = GeoPoint(43.252, -126.453),
            query = TransitJourneyQuery(
                departureTime = "2026-07-29T08:50:00+09:00",
                routingPreference = TransitRoutingPreference.LESS_WALKING,
                transitTravelModes = setOf(TransitTravelMode.BUS, TransitTravelMode.TRAIN),
            ),
        )

        assertEquals(3, journey.legs.size)
        assertEquals("2026-07-29T00:00:00Z", journey.departureTime)
        assertEquals("2026-07-29T00:17:00Z", journey.arrivalTime)
        assertEquals(TravelMode.WALK, journey.legs.first().mode)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"transitRoutingPreference\":\"LESS_WALKING\""))
        assertTrue(body.contains("\"transitTravelModes\":[\"BUS\",\"TRAIN\"]"))
        val transit = journey.legs[1].transit!!
        assertEquals("JY", transit.line)
        assertEquals("Ueno", transit.direction)
        assertEquals("HEAVY_RAIL", transit.vehicleMode)
        assertEquals("Tokyo", transit.departureStop)
        assertEquals("Ueno", transit.arrivalStop)
        assertEquals("2026-07-29T00:03:00Z", transit.departureTime)
        assertEquals("2026-07-29T00:15:00Z", transit.arrivalTime)
        assertEquals("Asia/Tokyo", transit.departureTimeZone)
        assertEquals("Asia/Tokyo", transit.arrivalTimeZone)
        assertEquals(3, transit.stopCount)
        assertNull(transit.departurePlatform)
        assertTrue(transit.intermediateStops.isEmpty())
        assertTrue(journey.legs.all { it.source == GOOGLE_ROUTES_SOURCE })
    }

    @Test
    fun `the stops, the delay and the notices of a ride come along`() = runBlocking {
        val transit = """{"departureStop":"A","arrivalStop":"C","departureTime":"2026-07-29T00:03:00Z","scheduledDepartureTime":"2026-07-29T00:00:00Z",""" +
            """"arrivalTime":"2026-07-29T00:17:00Z","scheduledArrivalTime":"2026-07-29T00:17:00Z","realtime":true,"lineShortName":"T","service":"快速",""" +
            """"departurePlatform":"4","arrivalPlatform":" ","departureEntrance":"North","arrivalExit":"South","stopCount":2,""" +
            """"stops":[{"name":"B","departureTime":"2026-07-29T00:10:00Z","platform":"2"},{"name":" "}],""" +
            """"notices":[{"title":"Slow","text":"Slow today","updatedAt":"2026-07-28T23:00:00Z"},""" +
            """{"title":"First","summary":"Notice","presentation":"GOOGLE_WARNING","affectsRide":false},""" +
            """{"title":"Second","presentation":"GOOGLE_WARNING","affectsRide":true},""" +
            """{"title":"Other","presentation":"UNKNOWN"}],"laterDepartures":["2026-07-29T00:18:00Z"]}"""
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":5000,"durationSeconds":840,"legs":[{"distanceMeters":5000,"durationSeconds":840,"steps":[{"travelMode":"TRANSIT","distanceMeters":5000,"durationSeconds":840,"encodedPolyline":"_ulLnnqC_mqNvxq`@","transit":$transit}]}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        val journey = BackendTransitJourneyProvider(api).journey(GeoPoint(38.5, -120.2), GeoPoint(43.252, -126.453), TransitJourneyQuery(departureTime = "2026-07-29T08:50:00+09:00"))
        val ride = journey.legs.single().transit!!

        assertEquals("快速", ride.service)
        assertTrue(ride.realtime)
        assertEquals("2026-07-29T00:00:00Z" to "2026-07-29T00:17:00Z", ride.scheduledDepartureTime to ride.scheduledArrivalTime)
        assertEquals("4", ride.departurePlatform)
        assertNull("an empty platform is none", ride.arrivalPlatform)
        assertEquals("North" to "South", ride.departureEntrance to ride.arrivalExit)
        assertEquals(listOf(RideStop("B", departureTime = "2026-07-29T00:10:00Z", platform = "2")), ride.intermediateStops)
        assertEquals(listOf(
            RideNotice("Slow", "Slow today", "2026-07-28T23:00:00Z"),
            RideNotice("First", presentation = NoticePresentation.GOOGLE_WARNING, summary = "Notice"),
            RideNotice("Second", presentation = NoticePresentation.GOOGLE_WARNING),
            RideNotice("Other"),
        ), ride.notices)
        assertTrue(ride.notices.none { it.warnsAboutRide })
        assertEquals(listOf("2026-07-29T00:18:00Z"), ride.laterDepartures)
    }

    @Test
    fun `Japan transit from Transitous keeps its provider and credit on every leg`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":5200,"durationSeconds":1020,"legs":[{"distanceMeters":5200,"durationSeconds":1020,"steps":[{"travelMode":"WALK","distanceMeters":200,"durationSeconds":180,"encodedPolyline":"_p~iF~ps|U_ulLnnqC"},{"travelMode":"TRANSIT","distanceMeters":5000,"durationSeconds":840,"encodedPolyline":"_ulLnnqC_mqNvxq`@","transit":{"departureStop":"A","arrivalStop":"B","departureTime":"2026-07-29T00:03:00Z","arrivalTime":"2026-07-29T00:17:00Z","lineShortName":"T","vehicleType":"HEAVY_RAIL","stopCount":4}}]}],"provider":"TRANSITOUS","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )

        val journey = BackendTransitJourneyProvider(api).journey(
            from = GeoPoint(35.0, 139.0),
            to = GeoPoint(35.1, 139.1),
            query = TransitJourneyQuery(departureTime = "2026-07-29T09:00:00+09:00"),
            context = RoutingProviderContext.TRANSITOUS,
        )

        assertTrue(journey.legs.any { it.mode == TravelMode.TRANSIT })
        assertTrue(journey.legs.all { it.provider == MapProvider.TRANSITOUS })
        assertTrue(journey.legs.all { it.source == TRANSITOUS_SOURCE })
        assertTrue(server.takeRequest().path.orEmpty().startsWith("/v3/route"))
    }

    @Test
    fun `a walk served in place of a Transitous ride keeps the requested time and Google as its source`() = runBlocking {
        val from = GeoPoint(38.5, -120.2)
        val to = GeoPoint(43.252, -126.453)
        server.enqueue(MockResponse().setBody(servedWalk(provider = "GOOGLE")))
        server.enqueue(MockResponse().setBody(servedWalk(provider = "GOOGLE")))
        val provider = BackendTransitJourneyProvider(api)

        val departing = provider.journey(
            from, to, TransitJourneyQuery(departureTime = "2026-07-29T09:00:00+09:00"), RoutingProviderContext.TRANSITOUS,
        )
        val arriving = provider.journey(
            from, to, TransitJourneyQuery(arrivalTime = "2026-07-29T10:00:00+09:00"), RoutingProviderContext.TRANSITOUS,
        )

        assertEquals("2026-07-29T09:00:00+09:00", departing.departureTime)
        assertEquals("2026-07-29T09:10:00+09:00", departing.arrivalTime)
        assertEquals("2026-07-29T09:50:00+09:00", arriving.departureTime)
        assertEquals("2026-07-29T10:00:00+09:00", arriving.arrivalTime)
        val leg = departing.legs.single()
        assertEquals(TravelMode.WALK, leg.mode)
        assertEquals(MapProvider.GOOGLE, leg.provider)
        assertEquals(GOOGLE_ROUTES_SOURCE, leg.source)
        assertEquals(from to to, leg.from to leg.to)
        assertEquals(3, leg.geometry.size)
        assertEquals("直行", leg.steps.single().instruction)
        repeat(2) { assertEquals("1", server.takeRequest().getHeader(BackendApi.WALK_FALLBACK_HEADER)) }
    }

    @Test
    fun `a walk served in the AMap region stays with AMap`() = runBlocking {
        val api = savedAnswer(servedWalk(provider = "AMAP"))

        val journey = BackendTransitJourneyProvider(api).journey(
            from = GeoPoint(38.5, -120.2),
            to = GeoPoint(43.252, -126.453),
            query = TransitJourneyQuery(departureTime = "2026-07-29T09:00:00+08:00"),
            context = RoutingProviderContext.AMAP,
        )

        assertEquals(MapProvider.AMAP, journey.legs.single().provider)
        assertEquals(600.0, journey.legs.single().durationSeconds, 0.0)
    }

    @Test
    fun `a served walk must be one stretch`() {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":0,"durationSeconds":0,"legs":[],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1","servedMode":"WALK"}""",
            ),
        )
        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                BackendTransitJourneyProvider(api).journey(
                    from = GeoPoint(35.0, 139.0),
                    to = GeoPoint(35.001, 139.0),
                    query = TransitJourneyQuery(departureTime = "2026-07-29T09:00:00+09:00"),
                    context = RoutingProviderContext.TRANSITOUS,
                )
            }
        }
    }

    private fun servedWalk(provider: String): String =
        """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC_mqNvxq`@","steps":[{"travelMode":"WALK","distanceMeters":1000,"durationSeconds":600,"instruction":"直行"}]}],"provider":"$provider","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1","servedMode":"WALK"}"""

    @Test
    fun `arrive-by journey includes the trailing walk in its actual arrival`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":5200,"durationSeconds":1020,"legs":[{"distanceMeters":5200,"durationSeconds":1020,"steps":[{"travelMode":"WALK","distanceMeters":200,"durationSeconds":180},{"travelMode":"TRANSIT","distanceMeters":4800,"durationSeconds":720,"transit":{"departureStop":"A","arrivalStop":"B","departureTime":"2026-07-29T09:03:00+09:00","arrivalTime":"2026-07-29T09:15:00+09:00","lineShortName":"T","vehicleType":"TRAIN","stopCount":3}},{"travelMode":"WALK","distanceMeters":200,"durationSeconds":120}]}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )

        val journey = BackendTransitJourneyProvider(api).journey(
            from = GeoPoint(38.5, -120.2),
            to = GeoPoint(43.252, -126.453),
            query = TransitJourneyQuery(arrivalTime = "2026-07-29T09:30:00+09:00"),
        )

        assertEquals("2026-07-29T09:00:00+09:00", journey.departureTime)
        assertEquals("2026-07-29T09:17:00+09:00", journey.arrivalTime)
        assertEquals(TravelMode.WALK, journey.legs.last().mode)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"arrivalTime\":\"2026-07-29T09:30:00+09:00\""))
        assertTrue(!body.contains("departureTime"))
    }

    @Test
    fun `transit provider rejects positive route without transit step evidence`() {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":1200,"durationSeconds":600,"legs":[{"distanceMeters":1200,"durationSeconds":600,"steps":[]}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )

        val exception = assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                BackendTransitJourneyProvider(api).journey(
                    from = GeoPoint(35.0, 139.0),
                    to = GeoPoint(35.01, 139.01),
                    query = TransitJourneyQuery(departureTime = "2026-07-29T09:00:00+09:00"),
                )
            }
        }

        assertTrue(exception.cause?.message.orEmpty().contains("contains no steps"))
    }

    @Test
    fun `transit provider preserves zero-distance route as a non-transit connector`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"distanceMeters":0,"durationSeconds":0,"legs":[{"distanceMeters":0,"durationSeconds":0,"steps":[]}],"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
            ),
        )
        val coordinate = GeoPoint(35.0, 139.0)

        val journey = BackendTransitJourneyProvider(api).journey(
            from = coordinate,
            to = coordinate,
            query = TransitJourneyQuery(departureTime = "2026-07-29T09:00:00+09:00"),
        )

        assertEquals(TravelMode.WALK, journey.legs.single().mode)
        assertEquals(0.0, journey.legs.single().distanceMeters, 0.0)
        assertEquals(coordinate, journey.legs.single().from)
        assertEquals(coordinate, journey.legs.single().to)
    }

    @Test
    fun `AMap road route without a polyline is drawn as a straight line between its ends`() = runBlocking {
        val api = savedAnswer(
            """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[]}],"provider":"AMAP","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
        )
        val from = GeoPoint(30.0, 120.0)
        val to = GeoPoint(30.1, 120.1)

        val route = BackendRoadRoutingProvider(api).directions(
            TravelMode.WALK,
            listOf(from, to),
            RoutingProviderContext.AMAP,
        )

        assertEquals(listOf(from, to), route.segments.single().geometry)
    }

    @Test
    fun `AMap nontrivial transit route rejects missing geometry`() {
        val api = savedAnswer(
            """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[{"travelMode":"TRANSIT","distanceMeters":1000,"durationSeconds":600,"transit":{"lineShortName":"T","vehicleType":"BUS"}}]}],"provider":"AMAP","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
        )

        assertThrows(ApiException.InvalidResponse::class.java) {
            runBlocking {
                BackendTransitJourneyProvider(api).journey(
                    from = GeoPoint(30.0, 120.0),
                    to = GeoPoint(30.1, 120.1),
                    query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
                    context = RoutingProviderContext.AMAP,
                )
            }
        }
    }

    @Test
    fun `AMap transit with a change becomes one leg per walk and ride`() = runBlocking {
        val api = savedAnswer(
            """{"distanceMeters":13380,"durationSeconds":1835,"encodedPolyline":"skbvD_ol{UglR_pR","legs":[{"distanceMeters":13380,"durationSeconds":1835,"steps":[{"travelMode":"WALK","distanceMeters":100,"durationSeconds":90,"encodedPolyline":"skbvD_ol{UsD?","instruction":"Walk north"},{"travelMode":"WALK","distanceMeters":110,"durationSeconds":95,"encodedPolyline":"gqbvD_ol{UgE?","instruction":"Walk on"},{"travelMode":"TRANSIT","distanceMeters":6000,"durationSeconds":900,"encodedPolyline":"owbvD_ol{U_kHowH","transit":{"lineName":"Line 1","vehicleType":"SUBWAY","departureStop":"Stop A","arrivalStop":"Stop B"}},{"travelMode":"WALK","distanceMeters":110,"durationSeconds":0,"encodedPolyline":"oclvDogv{UgE?"},{"travelMode":"TRANSIT","distanceMeters":7000,"durationSeconds":600,"transit":{"lineName":"Line 2","vehicleType":"TRAIN","departureStop":"Stop C","arrivalStop":"Stop D"}},{"travelMode":"WALK","distanceMeters":60,"durationSeconds":50,"encodedPolyline":"wuuvD_``|UcB?"}]}],"provider":"AMAP","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
        )
        val from = GeoPoint(30.0, 120.0)
        val to = GeoPoint(30.1, 120.1)

        val legs = BackendTransitJourneyProvider(api).journey(
            from = from,
            to = to,
            query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
            context = RoutingProviderContext.AMAP,
        ).legs

        assertEquals(
            listOf(TravelMode.WALK, TravelMode.TRANSIT, TravelMode.WALK, TravelMode.TRANSIT, TravelMode.WALK),
            legs.map { it.mode },
        )
        assertEquals(listOf("Line 1", "Line 2"), legs.mapNotNull { it.transit?.line })
        assertEquals(listOf("Walk north", "Walk on"), legs.first().steps.map { it.instruction })
        assertEquals(210.0, legs.first().distanceMeters, 0.0)
        assertEquals(185.0, legs.first().durationSeconds, 0.0)
        assertEquals("a walk AMap gives no time for is estimated", 88.0, legs[2].durationSeconds, 0.0)
        assertEquals("the trip still starts and ends at the chosen places", from to to, legs.first().from to legs.last().to)
        // A ride without a shape of its own runs to where the next walk begins, so it is not over at once.
        assertEquals(GeoPoint(30.051, 120.05), legs[3].from)
        assertEquals(GeoPoint(30.099, 120.1), legs[3].to)
        assertEquals(listOf(legs[3].from, legs[3].to), legs[3].geometry)
        assertTrue(legs.all { it.provider == MapProvider.AMAP && it.source == AMAP_WEB_SERVICE_SOURCE })
    }

    @Test
    fun `a walk that Google cuts up at its turns is one leg with a step for each`() = runBlocking {
        val (door, corner, crossing, station) = listOf(0.0 to 0.0, 0.001 to 0.0, 0.001 to 0.002, 0.003 to 0.002).map { GeoPoint(it.first, it.second) }
        val (exit, turn, place) = listOf(0.05 to 0.002, 0.051 to 0.002, 0.051 to 0.003).map { GeoPoint(it.first, it.second) }
        server.enqueue(
            MockResponse().setBody(
                googleTransit(
                    walkStep("向北走", 110, 90, door, corner),
                    // Now and then Google leaves out how long a step is.
                    walkStep("右转", 0, 0, corner, crossing),
                    walkStep("左转", 220, 180, crossing, station),
                    rideStep(station, exit),
                    walkStep("向北走", 110, 90, exit, turn),
                    walkStep(null, 111, 95, turn, place),
                ),
            ),
        )

        val legs = BackendTransitJourneyProvider(api).journey(GeoPoint(-0.0001, 0.0), GeoPoint(0.0512, 0.003), ANY_TIME).legs

        assertEquals(listOf(TravelMode.WALK to 3, TravelMode.TRANSIT to 1, TravelMode.WALK to 2), legs.map { it.mode to it.steps.size })
        val toStation = legs.first()
        assertEquals(listOf("向北走", "右转", "左转"), toStation.steps.map { it.instruction })
        assertEquals("each turn keeps its corner", listOf(door, corner, crossing), toStation.steps.map { it.coordinate })
        assertEquals("no corner comes twice", listOf(door, corner, crossing, station), toStation.geometry)
        assertEquals("what is known adds up", 330.0 to 270.0, toStation.distanceMeters to toStation.durationSeconds)
        assertEquals("the ends are Google's own", door to station, toStation.from to toStation.to)
        assertEquals(exit to place, legs.last().from to legs.last().to)
        assertEquals(listOf("向北走", RouteTextCopy.WALK_TO_NEXT), legs.last().steps.map { it.instruction })
    }

    @Test
    fun `two rides in a row stay two legs`() = runBlocking {
        val (first, change, last) = listOf(0.0, 0.05, 0.1).map { GeoPoint(it, 0.0) }
        server.enqueue(MockResponse().setBody(googleTransit(rideStep(first, change), rideStep(change, last))))

        val legs = BackendTransitJourneyProvider(api).journey(first, last, ANY_TIME).legs

        assertEquals(listOf(first to change, change to last), legs.map { it.from to it.to })
        assertTrue(legs.all { it.transit?.line == "L" })
    }

    @Test
    fun `the end of a mainland line is told apart from its name, and other names stay as they are`() = runBlocking {
        fun ride(provider: String) =
            """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[{"travelMode":"TRANSIT","distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC","transit":{"lineName":"2号线(东站--西站)","vehicleType":"SUBWAY"}}]}],"provider":"$provider","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}"""

        val (mainland, elsewhere) = listOf(RoutingProviderContext.AMAP, RoutingProviderContext.GOOGLE).map { context ->
            BackendTransitJourneyProvider(savedAnswer(ride(context.provider.name))).journey(
                from = GeoPoint(38.5, -120.2),
                to = GeoPoint(40.7, -120.95),
                query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
                context = context,
            ).legs.single()
        }

        assertEquals("2号线" to "西站", mainland.transit?.let { it.line to it.direction })
        assertEquals("2号线 · 开往 西站", mainland.steps.single().instruction)
        assertEquals("2号线(东站--西站)" to null, elsewhere.transit?.let { it.line to it.direction })
    }

    @Test
    fun `a line keeps the colours its service gives, and AMap's gets the one of its city`() = runBlocking {
        fun ride(provider: String, transit: String) =
            """{"distanceMeters":1000,"durationSeconds":600,"legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[{"travelMode":"TRANSIT","distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC","transit":$transit}]}],"provider":"$provider","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}"""
        val here = ChineseLineColors(listOf(ChineseLineColors.Line("2", "", "#00629b", 38.0, -121.0, 41.0, -120.0)))
        suspend fun colorsOf(context: RoutingProviderContext, transit: String): Pair<String?, String?>? {
            val api = savedAnswer(ride(context.provider.name, transit))
            return BackendTransitJourneyProvider(api) { here }.journey(
                from = GeoPoint(38.5, -120.2),
                to = GeoPoint(40.7, -120.95),
                query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
                context = context,
            ).legs.single().transit?.let { it.lineColor to it.lineTextColor }
        }
        val google = RoutingProviderContext.GOOGLE
        val amap = RoutingProviderContext.AMAP

        assertEquals("#f25210" to "#000000", colorsOf(google, """{"lineName":"中央线","lineColor":"#F25210","lineTextColor":"000000"}"""))
        assertEquals("no colour is made up", null to null, colorsOf(google, """{"lineName":"地铁2号线","vehicleType":"SUBWAY"}"""))
        assertEquals("nor taken from nonsense", null to null, colorsOf(google, """{"lineColor":"red","lineTextColor":"#000000"}"""))
        assertEquals("#00629b" to null, colorsOf(amap, """{"lineName":"地铁2号线(东站--西站)","vehicleType":"SUBWAY"}"""))
        assertEquals("a bus has the number, not the line", null to null, colorsOf(amap, """{"lineName":"2号线(东站--西站)","vehicleType":"BUS"}"""))
    }

    @Test
    fun `AMap transit keeps the stop endpoints and draws the backend's WGS84 shape`() = runBlocking {
        val api = savedAnswer(
            """{"distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC","legs":[{"distanceMeters":1000,"durationSeconds":600,"steps":[{"travelMode":"TRANSIT","distanceMeters":1000,"durationSeconds":600,"encodedPolyline":"_p~iF~ps|U_ulLnnqC","transit":{"lineShortName":"T","vehicleType":"BUS"}}]}],"provider":"AMAP","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}""",
        )
        val from = GeoPoint(30.0, 120.0)
        val to = GeoPoint(30.1, 120.1)

        val journey = BackendTransitJourneyProvider(api).journey(
            from = from,
            to = to,
            query = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00"),
            context = RoutingProviderContext.AMAP,
        )

        val leg = journey.legs.single()
        assertEquals(from, leg.from)
        assertEquals(to, leg.to)
        assertEquals(MapProvider.AMAP, leg.provider)
        assertEquals(CoordinateSystem.WGS84, leg.coordinateSystem)
        assertEquals(AMAP_WEB_SERVICE_SOURCE, leg.source)
        assertTrue(leg.geometry.isNotEmpty())
        assertTrue(leg.geometry.first() != from)
    }

    // Exercise legacy geometry and stop decoding without enabling server dispatch for domestic routes.
    private fun savedAnswer(body: String): RoutesApi = object : RoutesApi by api {
        override suspend fun route(
            mode: TravelMode,
            locations: List<GeoPoint>,
            departureTime: String?,
            arrivalTime: String?,
            transitRoutingPreference: cn.anitabi.navigator.core.model.TransitRoutingPreference,
            transitTravelModes: Set<cn.anitabi.navigator.core.model.TransitTravelMode>,
            expectedProvider: MapProvider,
            expectedCoordinateSystem: CoordinateSystem,
            walkFallbackProvider: MapProvider?,
        ): BackendRouteResponse {
            val json = Json { ignoreUnknownKeys = true }
            val data = json.parseToJsonElement(body).jsonObject
            assertEquals(expectedProvider.name, data.getValue("provider").jsonPrimitive.content)
            return BackendRouteResponse(
                distanceMeters = data.getValue("distanceMeters").jsonPrimitive.double,
                durationSeconds = data.getValue("durationSeconds").jsonPrimitive.double,
                encodedPolyline = data["encodedPolyline"]?.jsonPrimitive?.content,
                legs = json.decodeFromJsonElement<List<BackendRouteLeg>>(data.getValue("legs")),
                provider = expectedProvider,
                coordinateSystem = expectedCoordinateSystem,
                regionDataVersion = "TEST_ONLY-v1",
                walkFallback = data["servedMode"]?.jsonPrimitive?.content == "WALK",
            )
        }
    }

    private fun googleTransit(vararg steps: String): String =
        """{"distanceMeters":9000,"durationSeconds":1800,"legs":[{"distanceMeters":9000,"durationSeconds":1800,"steps":[${steps.joinToString(",")}]}],""" +
            """"provider":"GOOGLE","coordinateSystem":"WGS84","regionDataVersion":"TEST_ONLY-v1"}"""

    private fun walkStep(words: String?, meters: Int, seconds: Int, vararg way: GeoPoint): String =
        """{"travelMode":"WALK","distanceMeters":$meters,"durationSeconds":$seconds,"encodedPolyline":"${way.encoded()}"""" +
            words?.let { ""","instruction":"$it"""" }.orEmpty() + "}"

    private fun rideStep(vararg way: GeoPoint): String =
        """{"travelMode":"TRANSIT","distanceMeters":5000,"durationSeconds":600,"encodedPolyline":"${way.encoded()}","transit":{"lineShortName":"L"}}"""

    private fun Array<out GeoPoint>.encoded(): String = PolylineEncoder.encode(toList()).replace("\\", "\\\\")

    private companion object {
        val ANY_TIME = TransitJourneyQuery(departureTime = "2026-08-10T09:00:00+08:00")
    }
}
