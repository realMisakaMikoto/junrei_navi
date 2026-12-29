package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineDecoder
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.web.MapFailure
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal fun baiduFixture(name: String) =
    checkNotNull(BaiduParsingTest::class.java.getResource("/baidu-web/$name.json")).readText()

class BaiduParsingTest {
    private val start = GeoPoint(39.9042, 116.4074)
    private val end = GeoPoint(39.905, 116.42)

    @Test fun onlySubMetrePairsThatMatchBothBaiduRequestCoordinatesAreStationary() {
        val centers = listOf(
            GeoPoint(39.9042, 116.4074), GeoPoint(23.1291, 113.2644), GeoPoint(30.5728, 104.0668),
            GeoPoint(45.7569, 126.6424), GeoPoint(22.5431, 114.0579), GeoPoint(43.8256, 87.6168),
        )
        for (from in centers) {
            var stationary = 0
            var separate = 0
            for (x in -9..9) for (y in -9..9) {
                if (x == 0 && y == 0) continue
                val to = GeoPoint(from.latitude + y * 1e-6, from.longitude + x * 1e-6)
                val url = baiduRoute(TravelMode.WALK, from, to, Instant.EPOCH)
                val same = url.queryParameter("sn")!!.replace("起点", "") == url.queryParameter("en")!!.replace("终点", "")
                val close = TourOptimizer.haversineMeters(from, to) < 1.0
                assertEquals(same && close, sameBaiduStop(from, to))
                if (same && close) stationary++
                if (!same && close) separate++
            }
            assertTrue(stationary > 0 && separate > 0)
        }
    }

    @Test fun projectionAndAllFourRequestModes() {
        val points = listOf(start, GeoPoint(31.2304, 121.4737), GeoPoint(23.12, 113.26), GeoPoint(45.76, 126.6))
        for (p in points) assertTrue(TourOptimizer.haversineMeters(p, Bd09.unproject(Bd09.project(p))) < 0.5)
        val instant = Instant.parse("2026-12-27T09:00:55Z")
        for ((mode, kind) in listOf(TravelMode.WALK to "walk", TravelMode.BIKE to "cycle", TravelMode.DRIVE to "nav", TravelMode.TRANSIT to "bt")) {
            val url = baiduRoute(mode, start, end, instant)
            assertEquals("map.baidu.com", url.host)
            assertEquals(kind, url.queryParameter("qt"))
            assertTrue(url.queryParameter("sn")!!.contains("起点"))
            if (mode == TravelMode.TRANSIT) assertEquals("2026-12-27T17:00:55", url.queryParameter("exptime"))
        }
        val term = "广州 & A+/空格#?"
        assertEquals(term, BaiduTask.place(term).page.queryParameter("query"))
    }

    @Test fun roadFixturesPreserveShapesAndTimings() {
        fun checkRoad(name: String, mode: TravelMode, distance: Int, seconds: Int, count: Int) {
            val leg = roadLeg(baiduAnswer(baiduFixture(name)), mode, 50_000).leg
            assertEquals(distance.toDouble(), leg.distanceMeters, 0.0)
            assertEquals(seconds.toDouble(), leg.durationSeconds, 0.0)
            assertEquals(count, leg.steps.size)
            assertEquals(leg.durationSeconds, leg.steps.sumOf { it.durationSeconds }, 0.001)
            assertEquals("DESTINATION", leg.steps.last().maneuver)
            assertTrue(leg.steps.none { it.instruction.orEmpty().contains("<") })
            val points = PolylineDecoder.decode(leg.encodedPolyline!!, 5)
            if (mode == TravelMode.WALK) assertEquals(229, points.size)
            if (mode == TravelMode.DRIVE) assertTrue(leg.steps.all { it.durationSeconds > 0 })
            assertTrue(points.size >= 2)
        }
        checkRoad("walk", TravelMode.WALK, 5076, 4581, 28)
        checkRoad("cycle", TravelMode.BIKE, 6402, 2254, 20)
        checkRoad("drive", TravelMode.DRIVE, 5435, 1391, 18)
    }

    @Test fun anInvalidRoadAlternativeDoesNotHideAValidOne() {
        for ((name, mode) in listOf("walk" to TravelMode.WALK, "cycle" to TravelMode.BIKE, "drive" to TravelMode.DRIVE)) {
            val answer = baiduAnswer(baiduFixture(name))
            val content = answer.content!!.jsonObject
            val good = content.getValue("routes").jsonArray.first()
            val bad = JsonObject(emptyMap())
            fun candidates(vararg routes: JsonElement) = BaiduAnswer(
                answer.type, routes.size, JsonObject(content + ("routes" to JsonArray(routes.toList()))), answer.city,
            )
            assertEquals(roadLeg(answer, mode, 50_000).shape, roadLeg(candidates(bad, good), mode, 50_000).shape)
            assertThrows(MapFailure::class.java) { roadLeg(candidates(bad, bad), mode, 50_000) }
        }
    }

    @Test fun challengePrecedesMissingTypeAndNoRoute() {
        val check = """{"result":{"anti_session":{"need_recaptcha":true},"total":0}}"""
        assertEquals(MapFailure.Kind.CHECK, assertThrows(MapFailure::class.java) { baiduAnswer(check) }.kind)
        assertEquals(MapFailure.Kind.NO_ROUTE, assertThrows(MapFailure::class.java) {
            baiduAnswer("""{"result":{"type":14,"error":6}}""")
        }.kind)
        assertEquals(MapFailure.Kind.CHANGED, assertThrows(MapFailure::class.java) { baiduAnswer("not json") }.kind)
    }

    @Test fun cityTransitKeepsWaitTimesGatesStopsAndDirections() = runBlocking {
        val route = transitLeg(baiduAnswer(baiduFixture("transit")), start, end) { url ->
            val fixture = if (url.queryParameter("uid") == "3e210d94b51b7a184107c1b7") "bsl-line1" else "bsl-line2"
            baiduAnswer(baiduFixture(fixture))
        }.leg
        assertEquals(7108.0, route.distanceMeters, 0.0)
        assertEquals(3480.0, route.durationSeconds, 0.0)
        assertEquals(3180.0, route.steps.sumOf { it.durationSeconds }, 0.0)
        assertEquals(listOf("WALK","TRANSIT","WALK","TRANSIT","WALK"), route.steps.map { it.travelMode })
        val first = route.steps[1].transit!!
        assertEquals("天安门东", first.departureStop)
        assertEquals("建国门", first.arrivalStop)
        assertEquals("地铁1号线八通线(苹果园-环球度假区)", first.lineName)
        assertEquals("B东北口", first.departureEntrance)
        assertEquals("05:21", first.firstDeparture)
        assertEquals("00:05", first.lastDeparture)
        assertEquals(listOf("王府井","东单"), first.stops.map { it.name })
        assertTrue(first.stops.all { it.coordinate!!.longitude in 116.38..116.46 })
        assertEquals("C东南口", route.steps[3].transit!!.arrivalExit)
    }

    @Test fun missingShapesCanUseALaterCompletePlanInTheSameAnswer() = runBlocking {
        val source = baiduAnswer(baiduFixture("transit"))
        val good = source.content!!.jsonArray.first().jsonObject
        val rides = good.getValue("lines").jsonArray.first().jsonArray
        val missing = JsonObject(rides.first().jsonObject - "geo")
        val partial = JsonObject(good + ("lines" to JsonArray(listOf(JsonArray(listOf(missing) + rides.drop(1))))))
        val answer = BaiduAnswer(source.type, 3, JsonArray(listOf(partial, partial, good)), source.city)
        var shapeCalls = 0
        val result = transitLeg(answer, start, end) { url ->
            if (url.queryParameter("qt") == "blg") {
                shapeCalls++
                throw MapFailure(MapFailure.Kind.UNAVAILABLE)
            }
            baiduAnswer(baiduFixture("bsl-line1"))
        }
        assertEquals(1, shapeCalls)
        assertEquals(2, result.leg.steps.count { it.transit != null })
        assertTrue(result.leg.steps.all { !it.encodedPolyline.isNullOrBlank() })
        val blocked = runCatching {
            transitLeg(answer, start, end) { throw MapFailure(MapFailure.Kind.CHECK) }
        }.exceptionOrNull()
        assertEquals(MapFailure.Kind.CHECK, (blocked as MapFailure).kind)
    }

    @Test fun verificationOnLineDetailsIsNotAnOptionalMiss() = runBlocking {
        val failure = runCatching {
            transitLeg(baiduAnswer(baiduFixture("transit")), start, end) { throw MapFailure(MapFailure.Kind.CHECK) }
        }.exceptionOrNull()
        assertEquals(MapFailure.Kind.CHECK, (failure as MapFailure).kind)
    }

    @Test fun turnBoundarySimplificationAndMalformedGeometry() {
        assertEquals("TURN_SLIGHT_RIGHT", turnName(-20.0))
        assertEquals("TURN_LEFT", turnName(45.0))
        assertEquals("UTURN_LEFT", turnName(160.0))
        val source = List(10_000) { GeoPoint(39.0, 116.0 + it * 0.00001) }
        assertEquals(listOf(source.first(), source.last()), thin(source, 2.0))
        assertThrows(MapFailure::class.java) { checkLength(listOf(start, end), 1_000_000.0) }
    }
}
