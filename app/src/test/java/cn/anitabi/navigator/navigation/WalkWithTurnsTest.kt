package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.stillWantsRoute
import cn.anitabi.navigator.core.routing.BackendRoadRoutingProvider
import cn.anitabi.navigator.core.routing.BackendTransitJourneyProvider
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.TransitPlanRequest
import cn.anitabi.navigator.data.network.backend.BackendMatrixResponse
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteResponse
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.RoutesApi
import cn.anitabi.navigator.ui.planner.JourneyRow
import cn.anitabi.navigator.ui.planner.groupTransitJourneySections
import cn.anitabi.navigator.ui.planner.rows
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Google gives every turn of a walk a step of its own. From its answer through the planner to
 * guidance it has to stay one walk: nobody comes past every corner, and underground nobody is seen.
 */
class WalkWithTurnsTest {
    private val shrine = PilgrimagePoint("神社", "神社", at(5_680, 250))
    private val harbour = PilgrimagePoint("海港", "海港", at(0, 0))

    private val toStation = walk(at(0, 0), "向北走" to at(200, 0), "右转" to at(200, 100), "左转" to at(280, 100))
    private val train = ride("L1", "A", "B", "10:10", "10:20", at(280, 100), at(5_280, 100))
    private val toShrine = walk(at(5_280, 100), "向北走" to at(5_340, 100), "右转" to at(5_340, 250), "左转" to at(5_680, 250))

    private val trip = trip(listOf(shrine), toStation + train + toShrine)

    @Test
    fun `every turn is told on the way, and where the walk leads only once`() {
        val guided = Guided(trip, now = "10:00")
        guided.walk(at(0, 0), at(200, 0), at(200, 100), at(280, 100))
        guided.waitUntil("10:20:05")
        guided.walk(at(5_280, 100), at(5_340, 100), at(5_340, 250), at(5_680, 250))

        assertEquals(
            listOf(
                "步行到 A，向北走", "右转", "左转", "乘坐 L1，在 B 下车", "准备在 B 下车",
                "步行到 神社，向北走", "右转", "左转", "已到 神社",
            ),
            guided.heard,
        )
    }

    @Test
    fun `corners close together are told one after the other, each while it is still ahead`() {
        val corners = arrayOf("向北走" to at(5_295, 100), "右转" to at(5_295, 120), "上天桥" to at(5_295, 120), "左转" to at(5_680, 120))
        val byTheStation = shrine.copy(coordinate = at(5_680, 120))
        val guided = Guided(trip(listOf(byTheStation), toStation + train + walk(at(5_280, 100), *corners)), now = "10:19", legIndex = 1)
        guided.waitUntil("10:20:05")
        val alreadyHeard = guided.heard.size

        guided.walk(at(5_280, 100), at(5_288, 100))
        assertEquals("a few steps before the first corner", listOf("右转"), guided.heard.drop(alreadyHeard))
        guided.walk(at(5_288, 100), at(5_295, 100), at(5_295, 120))
        assertEquals(listOf("右转", "上天桥", "左转"), guided.heard.drop(alreadyHeard))
    }

    @Test
    fun `a corner across the street is told once the walk gets there, after the crossing and the way back`() {
        val upAndBack = arrayOf("向北走" to at(5_380, 100), "过马路" to at(5_380, 125), "往回走" to at(5_330, 125), "左转" to at(5_330, 500))
        val inTheSideStreet = shrine.copy(coordinate = at(5_330, 500))
        val guided = Guided(trip(listOf(inTheSideStreet), toStation + train + walk(at(5_280, 100), *upAndBack)), now = "10:19", legIndex = 1)
        guided.waitUntil("10:20:05")
        val alreadyHeard = guided.heard.size

        guided.walk(at(5_280, 100), at(5_345, 100))
        assertEquals("the corner is 25 metres away, and 105 on foot", emptyList<String>(), guided.heard.drop(alreadyHeard))
        guided.walk(at(5_345, 100), at(5_380, 100), at(5_380, 125), at(5_330, 125), at(5_330, 160))
        assertEquals(listOf("过马路", "往回走", "左转"), guided.heard.drop(alreadyHeard))
    }

    @Test
    fun `a corner on the way back down the same pavement is told as well`() {
        val upAndBack = arrayOf("向北走" to at(5_430, 100), "往回走" to at(5_330, 100), "左转" to at(5_330, 500))
        val inTheSideStreet = shrine.copy(coordinate = at(5_330, 500))
        val guided = Guided(trip(listOf(inTheSideStreet), toStation + train + walk(at(5_280, 100), *upAndBack)), now = "10:19", legIndex = 1)
        guided.waitUntil("10:20:05")
        val alreadyHeard = guided.heard.size

        guided.walk(at(5_280, 100), at(5_430, 100), at(5_375, 100))
        assertEquals("the corner was passed on the way up, and is 45 metres off again", listOf("往回走"), guided.heard.drop(alreadyHeard))
        guided.walk(at(5_375, 100), at(5_330, 100), at(5_330, 160))
        assertEquals(listOf("往回走", "左转"), guided.heard.drop(alreadyHeard))
    }

    @Test
    fun `on the way up to a turn back nothing is told that comes after it`() {
        val shortWayBack = arrayOf("向北走" to at(5_430, 100), "往回走" to at(5_385, 100), "左转" to at(5_385, 500))
        val inTheSideStreet = shrine.copy(coordinate = at(5_385, 500))
        val guided = Guided(trip(listOf(inTheSideStreet), toStation + train + walk(at(5_280, 100), *shortWayBack)), now = "10:19", legIndex = 1)
        guided.waitUntil("10:20:05")
        val alreadyHeard = guided.heard.size

        guided.walk(at(5_280, 100), at(5_425, 100))
        assertEquals(listOf("往回走"), guided.heard.drop(alreadyHeard))
        guided.walk(at(5_425, 100), at(5_430, 100), at(5_390, 100))
        assertEquals(listOf("往回走", "左转"), guided.heard.drop(alreadyHeard))
    }

    /** Positions stray: one of them is a little further back than the last, and nearer to the other side. */
    @Test
    fun `just before a crossing nothing is told that comes after it`() {
        val upAndBack = arrayOf("向北走" to at(5_380, 100), "过马路" to at(5_380, 125), "往回走" to at(5_330, 125), "左转" to at(5_330, 500))
        val inTheSideStreet = shrine.copy(coordinate = at(5_330, 500))
        val guided = Guided(trip(listOf(inTheSideStreet), toStation + train + walk(at(5_280, 100), *upAndBack)), now = "10:19", legIndex = 1)
        guided.waitUntil("10:20:05")
        val alreadyHeard = guided.heard.size

        guided.walk(at(5_280, 100), at(5_351, 100), at(5_349, 105), at(5_378, 100))
        guided.wait(45)
        assertEquals(listOf("过马路"), guided.heard.drop(alreadyHeard))
        guided.walk(at(5_378, 100), at(5_380, 125), at(5_330, 125), at(5_330, 160))
        assertEquals(listOf("过马路", "往回走", "左转"), guided.heard.drop(alreadyHeard))
    }

    @Test
    fun `whoever crosses the street before the crossing is still told the corner on the other side`() {
        val farPavement = arrayOf("向北走" to at(5_580, 100), "过马路" to at(5_580, 125), "往回走" to at(5_480, 125), "左转" to at(5_480, 500))
        val inTheSideStreet = shrine.copy(coordinate = at(5_480, 500))
        val guided = Guided(trip(listOf(inTheSideStreet), toStation + train + walk(at(5_280, 100), *farPavement)), now = "10:19", legIndex = 1)
        guided.waitUntil("10:20:05")
        val alreadyHeard = guided.heard.size

        guided.walk(at(5_280, 100), at(5_360, 100), at(5_370, 125), at(5_445, 125))
        assertEquals("not at the side street yet", emptyList<String>(), guided.heard.drop(alreadyHeard))
        guided.walk(at(5_445, 125), at(5_475, 125))

        assertEquals(listOf("左转"), guided.heard.drop(alreadyHeard))
    }

    @Test
    fun `a place reached by a parallel street is ticked off`() {
        val guided = offTheTrain()
        // Out by another exit, and never within fifty metres of a corner of the route.
        guided.walk(at(5_280, 160), at(5_680, 160), at(5_680, 250))

        assertEquals(setOf(shrine.id), guided.progress.completedPointIds)
        assertEquals(NavigationState.DWELLING, guided.progress.state)
    }

    @Test
    fun `a corner where the position is only roughly known does not hold the walk up`() {
        val guided = offTheTrain()
        guided.walk(at(5_280, 100), at(5_340, 100), at(5_340, 140), accuracyMeters = 60.0)
        guided.walk(at(5_340, 140), at(5_340, 250), at(5_680, 250))

        assertEquals(setOf(shrine.id), guided.progress.completedPointIds)
    }

    @Test
    fun `one tap says that the place is reached, however many turns were still to come`() {
        val guided = offTheTrain()
        guided.engine.manualArrival()
        guided.wait(1)

        assertEquals(setOf(shrine.id), guided.progress.completedPointIds)
    }

    @Test
    fun `the walk into the station ends when the train leaves, also without a position at its last corner`() {
        val guided = Guided(trip, now = "10:00")
        guided.walk(at(0, 0), at(200, 0), at(200, 50))
        guided.waitUntil("10:10:05")

        assertEquals("乘坐 L1，在 B 下车", guided.heard.last())
        guided.waitUntil("10:20:01")
        assertEquals("准备在 B 下车", guided.heard.last())
    }

    @Test
    fun `both trains are led when they are changed underground`() {
        val change = walk(at(5_280, 100), "向东走" to at(5_280, 180), "左转" to at(5_380, 180))
        val secondTrain = ride("L2", "C", "D", "10:26", "10:36", at(5_380, 180), at(9_380, 180))
        val onTheSecondLine = shrine.copy(coordinate = at(9_500, 180))
        val lastWalk = walk(at(9_380, 180), "向北走" to at(9_500, 180))
        val guided = Guided(trip(listOf(onTheSecondLine), listOf(train) + change + secondTrain + lastWalk), now = "10:10")
        guided.waitUntil("10:36:01")

        assertEquals(
            listOf("乘坐 L1，在 B 下车", "准备在 B 下车", "步行到 C，向东走", "乘坐 L2，在 D 下车", "准备在 D 下车"),
            guided.heard,
        )
    }

    @Test
    fun `new times asked for on the way still fit after a corner`() {
        val onTheWalk = Guided(trip, now = "10:00")
        onTheWalk.walk(at(0, 0), at(100, 0))
        val askedOnTheWalk = onTheWalk.progress
        onTheWalk.walk(at(100, 0), at(200, 0), at(200, 60))
        assertTrue("更新班次", trip.stillWantsRoute(trip, askedOnTheWalk, onTheWalk.progress, onTheWalk.now))

        val both = trip(listOf(harbour, shrine), walk(at(-200, 0), "向北走" to at(0, 0)), toStation + train + toShrine)
        val leaving = Guided(both, now = "09:55")
        leaving.walk(at(-200, 0), at(0, 0))
        leaving.engine.leaveStop()
        val askedOnLeaving = leaving.progress
        assertEquals(NavigationState.NEXT_STOP, askedOnLeaving.state)
        leaving.walk(at(0, 0), at(200, 0), at(200, 60))
        assertTrue("去下一站", both.stillWantsRoute(both, askedOnLeaving, leaving.progress, leaving.now))
    }

    @Test
    fun `the plan lists the walk once, with its whole length and all its turns`() {
        val rows = groupTransitJourneySections(trip.legs).single().rows(trip)

        assertEquals(listOf("步行到 A", "L1", "步行到 神社"), rows.map(JourneyRow::title))
        assertEquals(listOf("向北走", "右转", "左转"), rows.last().directions)
        assertEquals(550.0, rows.last().leg.distanceMeters, 2.0)
        assertEquals(440.0, rows.last().leg.durationSeconds, 2.0)
    }

    private fun offTheTrain() = Guided(trip, now = "10:21", legIndex = trip.legs.indexOfFirst { it.transit != null } + 1)

    private fun trip(places: List<PilgrimagePoint>, vararg ways: List<BackendRouteStep>): TourPlan = runBlocking {
        val routes = GoogleAnswers(ways.toList())
        TourPlanner(BackendRoadRoutingProvider(routes), BackendTransitJourneyProvider(routes)).planTransit(
            TransitPlanRequest(
                anime = Anime(1, "作品"),
                selectedPoints = places,
                start = at(-200, 0),
                endPolicy = EndPolicy.OPEN,
                manualOrderPointIds = places.map(PilgrimagePoint::id),
                timeMode = TransitTimeMode.DEPART_AT,
                anchorTime = "2026-12-17T10:00:00Z",
            ),
        )
    }

    /** Guidance along [trip], told what the phone sees second by second, and what the user [heard] of it. */
    private class Guided(private val trip: TourPlan, now: String, legIndex: Int = 0) {
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex, state = NavigationState.NAVIGATING))
        val heard = mutableListOf<String>()
        var now: Long = millisAt(now)
            private set
        private var lastKey: String? = null

        val progress: NavigationProgress get() = engine.progress

        fun walk(vararg way: GeoPoint, accuracyMeters: Double = 10.0) {
            way.toList().zipWithNext { from, to -> pointsBetween(from, to) }.flatten().forEach { here ->
                listen(engine.onLocation(here, now, accuracyMeters))
                wait(1)
            }
        }

        fun wait(seconds: Int) = repeat(seconds) {
            now += 1_000L
            listen(engine.onTick(now))
        }

        fun waitUntil(clock: String) = wait(((millisAt(clock) - now) / 1_000L).toInt())

        private fun listen(update: NavigationUpdate) {
            if (update.announcementKey != lastKey) navigationSentence(trip, update).spoken?.let(heard::add)
            lastKey = update.announcementKey
        }
    }

    /** Gives one journey after the other, in the shape every route service is read into. */
    private class GoogleAnswers(ways: List<List<BackendRouteStep>>) : RoutesApi {
        private val left = ways.iterator()

        override suspend fun route(
            mode: TravelMode,
            locations: List<GeoPoint>,
            departureTime: String?,
            arrivalTime: String?,
            transitRoutingPreference: TransitRoutingPreference,
            transitTravelModes: Set<TransitTravelMode>,
            expectedProvider: MapProvider,
            expectedCoordinateSystem: CoordinateSystem,
            walkFallbackProvider: MapProvider?,
        ): BackendRouteResponse {
            val steps = left.next()
            val leg = BackendRouteLeg(steps.sumOf { it.distanceMeters }, steps.sumOf { it.durationSeconds }, steps = steps)
            return BackendRouteResponse(
                distanceMeters = leg.distanceMeters,
                durationSeconds = leg.durationSeconds,
                legs = listOf(leg),
                provider = MapProvider.GOOGLE,
                coordinateSystem = CoordinateSystem.WGS84,
                regionDataVersion = "TEST_ONLY-v1",
            )
        }

        override suspend fun matrix(
            mode: TravelMode,
            coordinates: List<GeoPoint>,
            objective: RouteObjective,
            departureTime: String?,
            expectedProvider: MapProvider,
            expectedCoordinateSystem: CoordinateSystem,
            firstIsOriginOnly: Boolean,
        ): BackendMatrixResponse = error("Nobody asks for a matrix of rides")
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_195.0
        const val WALKING_METERS_PER_SECOND = 1.25

        /** A made-up town in the sea of numbers only, measured in metres. */
        fun at(north: Int, east: Int) = GeoPoint(north / METERS_PER_DEGREE, east / METERS_PER_DEGREE)

        fun millisAt(clock: String): Long = Instant.parse("2026-12-17T${if (clock.length == 5) "$clock:00" else clock}Z").toEpochMilli()

        fun pointsBetween(from: GeoPoint, to: GeoPoint): List<GeoPoint> {
            val seconds = (TourOptimizer.haversineMeters(from, to) / WALKING_METERS_PER_SECOND).toInt()
            return (1..seconds).map { second ->
                val share = second.toDouble() / seconds
                GeoPoint(
                    from.latitude + (to.latitude - from.latitude) * share,
                    from.longitude + (to.longitude - from.longitude) * share,
                )
            }
        }

        fun walk(from: GeoPoint, vararg turns: Pair<String, GeoPoint>): List<BackendRouteStep> {
            val corners = listOf(from) + turns.map { it.second }
            return turns.mapIndexed { index, (words, to) ->
                val meters = TourOptimizer.haversineMeters(corners[index], to)
                BackendRouteStep(
                    travelMode = "WALK",
                    distanceMeters = meters,
                    durationSeconds = meters / WALKING_METERS_PER_SECOND,
                    encodedPolyline = PolylineEncoder.encode(listOf(corners[index], to)),
                    instruction = words,
                )
            }
        }

        fun ride(line: String, from: String, to: String, leaves: String, arrives: String, vararg way: GeoPoint) = BackendRouteStep(
            travelMode = "TRANSIT",
            distanceMeters = TourOptimizer.haversineMeters(way.first(), way.last()),
            durationSeconds = (millisAt(arrives) - millisAt(leaves)) / 1_000.0,
            encodedPolyline = PolylineEncoder.encode(way.toList()),
            transit = BackendTransitDetails(
                departureStop = from,
                arrivalStop = to,
                departureTime = Instant.ofEpochMilli(millisAt(leaves)).toString(),
                arrivalTime = Instant.ofEpochMilli(millisAt(arrives)).toString(),
                lineShortName = line,
                vehicleType = "SUBWAY",
            ),
        )
    }
}
