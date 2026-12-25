package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Nobody is seen underground, and the exits of a large station lie further from it than a position can
 * tell. Where no clock ends the ride, whoever has got off is found on the way to the place.
 */
class ExitFarFromTheStationTest {
    private val first = at(0, 0)
    private val station = at(10_000, 0)
    private val place = at(10_300, 900)
    private val lastWalk = listOf(station, at(10_300, 0), place)
    private val exits = listOf(at(10_000, 0), at(10_100, 0), at(10_000, -160), at(10_200, 0), at(10_000, 200), at(10_250, 120))

    /** AMap knows no times at all. */
    private val withoutTimes = TransitLegDetails(vehicleMode = "SUBWAY")
    private val gone = withoutTimes.copy(
        departureTime = Instant.ofEpochMilli(DEPARTURE).toString(),
        arrivalTime = Instant.ofEpochMilli(DEPARTURE + 1_200_000L).toString(),
    )

    @Test
    fun `whoever comes out far from the station is led to the place and seen there`() {
        for (exit in exits) for (ride in listOf(gone, withoutTimes)) for (legUnderWay in listOf(RIDE, WALK_TO_IT)) {
            val case = "exit at ${exit.metres()}, ${ride.arrivalTime ?: "no times"}, leg $legUnderWay"
            val guided = Guided(trip(ride, lastWalk), legUnderWay, hasOldTimes = ride == gone)
            guided.move(METERS_PER_SECOND_ON_FOOT, at(-20, 0), first)
            guided.waitUntil(DEPARTURE + 1_300_000L)

            guided.move(METERS_PER_SECOND_ON_FOOT, exit, at(10_300, 200))
            assertEquals("$case: on the way", LAST_WALK, guided.engine.progress.legIndex)
            guided.move(METERS_PER_SECOND_ON_FOOT, at(10_300, 200), place)

            assertEquals(case, setOf("b"), guided.engine.progress.completedPointIds)
        }
    }

    @Test
    fun `whoever takes another street is seen at the place at the latest`() {
        val guided = Guided(trip(withoutTimes, lastWalk), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_000, 200), at(10_000, 700), at(10_200, 900))
        assertEquals("on a street of their own", RIDE, guided.engine.progress.legIndex)
        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_200, 900), place)
        guided.stand(place, seconds = 20)

        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    /** The line is only known from stop to stop, and the tracks run beside it, by the place and along the way back to it. */
    @Test
    fun `a train that comes by the place is still the train`() {
        val byTheTracks = at(6_000, 310)
        val back = listOf(station, at(10_000, 310), byTheTracks)
        for (speed in listOf(6.0, 12.0, 25.0)) {
            val guided = Guided(trip(withoutTimes, back), RIDE)

            guided.move(speed, at(3_000, 300), at(6_020, 300))
            guided.stand(at(6_020, 300), seconds = 40)
            guided.move(speed, at(6_020, 300), at(9_700, 300))

            assertEquals("at $speed m/s", RIDE, guided.engine.progress.legIndex)
            assertEquals("at $speed m/s", emptySet<String>(), guided.engine.progress.completedPointIds)
        }
    }

    @Test
    fun `positions gone astray for some seconds take nobody off the train`() {
        val guided = Guided(trip(withoutTimes, lastWalk), RIDE)

        repeat(5) { round ->
            guided.stand(at(9_000 + round * 100, 0), seconds = 5)
            guided.stand(at(10_300, 400), seconds = 10)
        }

        assertEquals(RIDE, guided.engine.progress.legIndex)
    }

    @Test
    fun `a rough position now and then holds nobody up on the way to the place`() {
        val guided = Guided(trip(withoutTimes, lastWalk), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_200, 0), at(10_300, 200), roughEvery = 10)

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
    }

    @Test
    fun `whoever joins the walk in its last street is told that one`() {
        val streets = listOf(station, at(10_000, 120), at(10_300, 120), place)
        val guided = Guided(trip(withoutTimes, streets, streetNames = listOf("甲路", "乙路", "丙路")), RIDE)

        val told = guided.move(METERS_PER_SECOND_ON_FOOT, at(10_300, 180), at(10_300, 400)).last()

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals("丙路", told.instruction)
    }

    /** By taxi, with a bus of their own or on foot, before or after their ride has left. */
    @Test
    fun `whoever reaches the place without the ride is seen there, also while its times still hold`() {
        val aStreetOfTheirOwn = arrayOf(at(0, 600), at(9_000, 600), at(10_250, 900))
        for (secondsBeforeDeparture in listOf(-150, 1_200)) for (speed in listOf(METERS_PER_SECOND_ON_FOOT, 9.0)) {
            val case = "$speed m/s, $secondsBeforeDeparture s before the departure"
            val guided = Guided(trip(gone, lastWalk), WALK_TO_IT, startsAt = DEPARTURE - secondsBeforeDeparture * 1_000L)

            guided.move(speed, *aStreetOfTheirOwn)
            assertEquals("$case: on the way", WALK_TO_IT, guided.engine.progress.legIndex)
            guided.move(METERS_PER_SECOND_ON_FOOT, at(10_250, 900), place)
            guided.stand(place, seconds = 60)

            assertEquals(case, setOf("b"), guided.engine.progress.completedPointIds)
        }
    }

    /** The first ride ends underground, and the only exit near the way to the second one lies far from its station. */
    @Test
    fun `the change is found as well, and the second ride after it`() {
        val change = listOf(station, at(10_000, 600))
        val ways = listOf(leg(change), leg(listOf(at(10_000, 600), at(14_000, 600))).copy(mode = TravelMode.TRANSIT, transit = withoutTimes))
        val beyond = listOf(at(14_000, 600), at(14_300, 600))
        val guided = Guided(trip(withoutTimes, beyond, between = ways), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_000, 200), at(10_000, 420))
        assertEquals("on the way to the second ride", RIDE + 1, guided.engine.progress.legIndex)
        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_000, 420), at(10_000, 600))
        guided.stand(at(10_000, 600), seconds = 120)
        assertEquals("waiting for it", RIDE + 2, guided.engine.progress.legIndex)
        guided.move(12.0, at(10_000, 600), at(13_990, 600))
        guided.move(METERS_PER_SECOND_ON_FOOT, at(14_000, 600), at(14_300, 600))

        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `a ride whose times hold is ended by the clock`() {
        val guided = Guided(trip(gone, lastWalk), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_200, 0), at(10_300, 200))

        assertEquals(RIDE, guided.engine.progress.legIndex)
        assertEquals(LAST_WALK, guided.waitUntil(DEPARTURE + 1_205_000L).progress.legIndex)
    }

    /** The streets of the last way can have names, and other legs can come [between] the first ride and that way. */
    private fun trip(
        ride: TransitLegDetails,
        lastWay: List<GeoPoint>,
        streetNames: List<String> = emptyList(),
        between: List<TourLeg> = emptyList(),
    ): TourPlan {
        val goal = PilgrimagePoint("b", "b", lastWay.last())
        val streets = streetNames.mapIndexed { index, name -> RouteStep(name, 100.0, 80.0, coordinate = lastWay[index]) }
        return TourPlan(
            id = "tour",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = listOf(goal),
            orderedPoints = listOf(goal),
            legs = listOf(
                leg(listOf(at(-20, 0), first)),
                leg(listOf(first, station)).copy(mode = TravelMode.TRANSIT, transit = ride),
            ) + between + leg(lastWay).copy(destinationPointId = goal.id, steps = streets),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 1.0,
            attribution = listOf("TEST_ONLY"),
            initialStart = at(-20, 0),
            dwellMinutes = 15,
        )
    }

    private fun leg(way: List<GeoPoint>) = TourLeg(
        from = way.first(),
        to = way.last(),
        mode = TravelMode.WALK,
        geometry = way,
        steps = emptyList(),
        distanceMeters = way.zipWithNext(TourOptimizer::haversineMeters).sum(),
        durationSeconds = 1.0,
        source = "TEST_ONLY",
        destinationPointId = null,
    )

    /** Guidance on the leg at [legIndex], as a rule some minutes after the ride has left, told every second where the user is. */
    private class Guided(trip: TourPlan, legIndex: Int, hasOldTimes: Boolean = false, startsAt: Long = DEPARTURE + 150_000L) {
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex, state = NavigationState.NAVIGATING), hasOldTimes)
        private var now = startsAt

        fun move(metersPerSecond: Double, vararg way: GeoPoint, roughEvery: Int = Int.MAX_VALUE): List<NavigationUpdate> =
            way.toList().zipWithNext { from, to ->
                val seconds = (TourOptimizer.haversineMeters(from, to) / metersPerSecond).toInt()
                (0..seconds).map { second ->
                    seen(between(from, to, second.toDouble() / seconds), if (second % roughEvery == roughEvery - 1) 55.0 else 10.0)
                }
            }.flatten()

        fun stand(place: GeoPoint, seconds: Int) = repeat(seconds) { seen(place, accuracyMeters = 10.0) }

        private fun seen(place: GeoPoint, accuracyMeters: Double): NavigationUpdate {
            engine.onLocation(place, now, accuracyMeters)
            now += 1_000L
            return engine.onTick(now)
        }

        fun waitUntil(millis: Long): NavigationUpdate {
            while (now < millis) {
                now += 1_000L
                engine.onTick(now)
            }
            return engine.onTick(now)
        }
    }

    private companion object {
        const val DEPARTURE = 1_797_000_000_000L
        const val WALK_TO_IT = 0
        const val RIDE = 1
        const val LAST_WALK = 2
        const val METERS_PER_SECOND_ON_FOOT = 1.25
        const val METERS_PER_DEGREE = 111_195.0

        /** A made-up town in the sea of numbers only, in metres north and east of the first station. */
        fun at(north: Int, east: Int) = GeoPoint(north / METERS_PER_DEGREE, east / METERS_PER_DEGREE)

        fun GeoPoint.metres(): String = "${Math.round(latitude * METERS_PER_DEGREE)}, ${Math.round(longitude * METERS_PER_DEGREE)}"

        fun between(from: GeoPoint, to: GeoPoint, share: Double) = GeoPoint(
            from.latitude + (to.latitude - from.latitude) * share,
            from.longitude + (to.longitude - from.longitude) * share,
        )
    }
}
