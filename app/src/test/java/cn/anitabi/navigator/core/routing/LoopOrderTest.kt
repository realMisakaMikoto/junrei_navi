package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import java.time.OffsetDateTime
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A trip that leads back to where it began is put in order as the loop it is, and so is what is left of it. */
class LoopOrderTest {
    private val start = at(0.0, 0.0)

    /** Round the four of them is 6.2 km; the shortest way through them that may end anywhere is 7.3 km with the way back. */
    private val places = listOf(place("a", 1.0, 0.0), place("b", 2.0, 1.0), place("c", 1.0, 2.0), place("d", 0.0, 0.9))
    private val streets = Streets()
    private val planner = TourPlanner(streets, StraightRides)

    @Test
    fun `a loop on foot goes round and asks for as many travel times as before`() = runTest {
        val loop = planner.planRoad(road(places, EndPolicy.RETURN_TO_START))

        // Either way round is as long.
        assertTrue("${loop.ids()}", loop.ids() in setOf(listOf("d", "c", "b", "a"), listOf("a", "b", "c", "d")))
        assertEquals(6.2, loop.kilometres(), 0.05)
        // From five locations to each of the four places; nobody asks for the way back to the start.
        assertEquals(listOf(5), streets.matrices)
        assertEquals(20, streets.elements)
    }

    @Test
    fun `no loop asks for more travel times than an open trip through the same places`() = runTest {
        for (count in 1..30) {
            val ring = (1..count).map { place("p$it", cos(it * 2.4) * it, sin(it * 2.4) * it) }
            val asked = listOf(EndPolicy.OPEN, EndPolicy.RETURN_TO_START).map { end ->
                val fresh = Streets()
                TourPlanner(fresh, StraightRides).planRoad(road(ring, end))
                fresh.elements
            }
            assertTrue("$count places: $asked", asked.last() <= asked.first())
        }
    }

    @Test
    fun `the way back counts, so no loop is longer than the best open trip with the way back on top`() = runTest {
        val random = Random(20261223)
        repeat(300) { round ->
            val around = (1..random.nextInt(3, 10)).map { place("p$it", random.nextDouble(-2.0, 2.0), random.nextDouble(-2.0, 2.0)) }
            val detours = mutableMapOf<Set<GeoPoint>, Double>()
            val crooked = Streets { from, to -> detours.getOrPut(setOf(from, to)) { random.nextDouble(1.1, 1.8) } }
            val walks = TourPlanner(crooked, StraightRides)

            val open = walks.planRoad(road(around, EndPolicy.OPEN))
            val loop = walks.planRoad(road(around, EndPolicy.RETURN_TO_START))

            val openAndBack = open.kilometres() + crooked.meters(open.orderedPoints.last().coordinate, start) / 1_000
            assertTrue("round $round: ${loop.kilometres()} km instead of $openAndBack km", loop.kilometres() <= openAndBack + 1e-6)
        }
    }

    @Test
    fun `what is left of a loop still leads back the short way`() = runTest {
        val loops = listOf(
            planner.planRoad(road(places, EndPolicy.RETURN_TO_START)),
            planner.planTransit(transit(places, EndPolicy.RETURN_TO_START)),
        )
        for (loop in loops) {
            val rest = planner.replanRemaining(loop, places.last().coordinate, setOf("d"), NOW, keepOrder = false)

            assertEquals("${loop.mode}", listOf("c", "b", "a"), rest.ids())
            assertEquals(start, rest.legs.last().to)
        }
    }

    @Test
    fun `what is left of a ride to a chosen end is put in order with that end in mind`() = runTest {
        val line = listOf(place("ahead", 0.9, 0.0), place("behind", -1.0, 0.0), place("end", 5.0, 0.0))
        val trip = planner.planTransit(transit(line, EndPolicy.FIXED, "end"))
        assertEquals(listOf("behind", "ahead", "end"), trip.ids())

        assertEquals(trip.ids(), planner.replanRemaining(trip, start, emptySet(), NOW, keepOrder = false).ids())
    }

    private fun TourPlan.ids(): List<String> = orderedPoints.map(PilgrimagePoint::id)

    private fun TourPlan.kilometres(): Double = legs.sumOf(TourLeg::distanceMeters) / 1_000

    private fun road(places: List<PilgrimagePoint>, end: EndPolicy) = RoadPlanRequest(
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = places,
        start = start,
        mode = TravelMode.WALK,
        objective = RouteObjective.SHORTEST,
        endPolicy = end,
    )

    private fun transit(places: List<PilgrimagePoint>, end: EndPolicy, fixedEndPointId: String? = null) = TransitPlanRequest(
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = places,
        start = start,
        endPolicy = end,
        fixedEndPointId = fixedEndPointId,
        timeMode = TransitTimeMode.NOW,
        anchorTime = NOW,
    )

    /** Streets that are [detour] times as long as the straight lines. Remembers how much was asked for. */
    private class Streets(
        private val detour: (GeoPoint, GeoPoint) -> Double = { _, _ -> 1.0 },
    ) : ProviderAwareRoadRoutingProvider {
        val matrices = mutableListOf<Int>()

        /** As the server counts them: from every location to every one but the first. */
        val elements: Int get() = matrices.sumOf { it * (it - 1) }

        fun meters(from: GeoPoint, to: GeoPoint): Double = TourOptimizer.haversineMeters(from, to) * detour(from, to)

        override suspend fun matrixFromStart(
            mode: TravelMode,
            points: List<GeoPoint>,
            objective: RouteObjective,
            context: RoutingProviderContext,
        ): TravelMatrix {
            matrices += points.size
            val ways = points.map { from ->
                points.mapIndexed { to, point -> meters(from, point).takeUnless { to == 0 && from != point } }
            }
            return TravelMatrix(ways, ways)
        }

        override suspend fun matrix(
            mode: TravelMode,
            points: List<GeoPoint>,
            objective: RouteObjective,
            context: RoutingProviderContext,
        ): TravelMatrix = error("Only the ways from the start are asked for")

        override suspend fun directions(mode: TravelMode, points: List<GeoPoint>, context: RoutingProviderContext): RoadRoute = RoadRoute(
            points.zipWithNext { from, to ->
                RoadRouteSegment(listOf(from, to), emptyList(), meters(from, to), meters(from, to))
            },
        )

        override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix =
            error("Provider context is required")

        override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute = error("Provider context is required")
    }

    private object StraightRides : TransitJourneyProvider {
        override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney {
            val meters = TourOptimizer.haversineMeters(from, to)
            return TransitJourney(
                listOf(TourLeg(from, to, TravelMode.TRANSIT, listOf(from, to), emptyList(), meters, 60.0, "TEST_ONLY")),
                query.departureTime!!,
                OffsetDateTime.parse(query.departureTime).plusMinutes(1).toString(),
            )
        }
    }

    private companion object {
        const val NOW = "2026-12-22T09:00:00Z"
        const val KILOMETRES_PER_DEGREE = 111.195

        /** Kilometres east and north of a point on the equator, where a degree is as long both ways. */
        fun at(east: Double, north: Double) = GeoPoint(north / KILOMETRES_PER_DEGREE, east / KILOMETRES_PER_DEGREE)

        fun place(id: String, east: Double, north: Double) = PilgrimagePoint(id, id, at(east, north))
    }
}
