package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Town.ARRIVAL
import cn.anitabi.navigator.core.navigation.Town.DEPARTURE
import cn.anitabi.navigator.core.navigation.Town.LAST_WALK
import cn.anitabi.navigator.core.navigation.Town.METERS_PER_SECOND_ON_FOOT
import cn.anitabi.navigator.core.navigation.Town.RIDE
import cn.anitabi.navigator.core.navigation.Town.WALK_TO_IT
import cn.anitabi.navigator.core.navigation.Town.at
import cn.anitabi.navigator.core.navigation.Town.first
import cn.anitabi.navigator.core.navigation.Town.leg
import cn.anitabi.navigator.core.navigation.Town.metres
import cn.anitabi.navigator.core.navigation.Town.station
import cn.anitabi.navigator.core.navigation.Town.trip
import cn.anitabi.navigator.core.navigation.Town.withTimes
import cn.anitabi.navigator.core.navigation.Town.withoutTimes
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Nobody is seen underground, and the exits of a large station lie further from it than a position can
 * tell. Where no clock ends the ride, whoever has got off is found on the way to the place.
 */
class ExitFarFromTheStationTest {
    private val place = at(10_300, 900)
    private val lastWalk = listOf(station, at(10_300, 0), place)
    private val exits = listOf(at(10_000, 0), at(10_100, 0), at(10_000, -160), at(10_200, 0), at(10_000, 200), at(10_250, 120))

    @Test
    fun `whoever comes out far from the station is led to the place and seen there`() {
        for (exit in exits) for (ride in listOf(withTimes, withoutTimes)) for (legUnderWay in listOf(RIDE, WALK_TO_IT)) {
            val case = "exit at ${exit.metres()}, ${ride.arrivalTime ?: "no times"}, leg $legUnderWay"
            val guided = GuidedInTown(trip(ride, lastWalk), legUnderWay, hasOldTimes = ride == withTimes)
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
        val guided = GuidedInTown(trip(withoutTimes, lastWalk), RIDE)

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
            val guided = GuidedInTown(trip(withoutTimes, back), RIDE)

            guided.move(speed, at(3_000, 300), at(6_020, 300))
            guided.stand(at(6_020, 300), seconds = 40)
            guided.move(speed, at(6_020, 300), at(9_700, 300))

            assertEquals("at $speed m/s", RIDE, guided.engine.progress.legIndex)
            assertEquals("at $speed m/s", emptySet<String>(), guided.engine.progress.completedPointIds)
        }
    }

    @Test
    fun `positions gone astray for some seconds take nobody off the train`() {
        val guided = GuidedInTown(trip(withoutTimes, lastWalk), RIDE)

        repeat(5) { round ->
            guided.stand(at(9_000 + round * 100, 0), seconds = 5)
            guided.stand(at(10_300, 400), seconds = 10)
        }

        assertEquals(RIDE, guided.engine.progress.legIndex)
    }

    @Test
    fun `a rough position now and then holds nobody up on the way to the place`() {
        val guided = GuidedInTown(trip(withoutTimes, lastWalk), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_200, 0), at(10_300, 200), roughEvery = 10)

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
    }

    @Test
    fun `whoever joins the walk in its last street is told that one`() {
        val streets = listOf(station, at(10_000, 120), at(10_300, 120), place)
        val guided = GuidedInTown(trip(withoutTimes, streets, streetNames = listOf("甲路", "乙路", "丙路")), RIDE)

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
            val guided = GuidedInTown(trip(withTimes, lastWalk), WALK_TO_IT, startsAt = DEPARTURE - secondsBeforeDeparture * 1_000L)

            guided.move(speed, *aStreetOfTheirOwn)
            assertEquals("$case: on the way", WALK_TO_IT, guided.engine.progress.legIndex)
            guided.move(METERS_PER_SECOND_ON_FOOT, at(10_250, 900), place)
            guided.stand(place, seconds = 90)

            assertEquals(case, setOf("b"), guided.engine.progress.completedPointIds)
        }
    }

    /** The first ride ends underground, and the only exit near the way to the second one lies far from its station. */
    @Test
    fun `the change is found as well, and the second ride after it`() {
        val change = listOf(station, at(10_000, 600))
        val ways = listOf(leg(change), leg(listOf(at(10_000, 600), at(14_000, 600))).copy(mode = TravelMode.TRANSIT, transit = withoutTimes))
        val beyond = listOf(at(14_000, 600), at(14_300, 600))
        val guided = GuidedInTown(trip(withoutTimes, beyond, between = ways), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_000, 200), at(10_000, 420))
        assertEquals("on the way to the second ride", RIDE + 1, guided.engine.progress.legIndex)
        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_000, 420), at(10_000, 600))
        guided.stand(at(10_000, 600), seconds = 120)
        assertEquals("waiting for it", RIDE + 2, guided.engine.progress.legIndex)
        guided.move(12.0, at(10_000, 600), at(13_990, 600))
        guided.move(METERS_PER_SECOND_ON_FOOT, at(14_000, 600), at(14_300, 600))

        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    /** Both trains are still to leave by the plan, and nobody saw them board the one they came by. */
    @Test
    fun `whoever has come earlier some other way is led through the change`() {
        val later = withTimes.copy(departureTime = "2099-01-01T00:00:00Z", arrivalTime = "2099-01-01T00:20:00Z")
        val change = listOf(station, at(10_000, 600))
        val ways = listOf(leg(change), leg(listOf(at(10_000, 600), at(14_000, 600))).copy(mode = TravelMode.TRANSIT, transit = later))
        val plan = trip(withTimes, listOf(at(14_000, 600), at(14_300, 600)), between = ways)
        val guided = GuidedInTown(plan, WALK_TO_IT, startsAt = DEPARTURE - 600_000L)

        guided.stand(at(-400, 0), seconds = 5)
        assertEquals(WALK_TO_IT, guided.engine.progress.legIndex)
        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_000, 200), at(10_000, 420))

        assertEquals("on the way to the second train", RIDE + 1, guided.engine.progress.legIndex)
    }

    /** The train before the planned one, or a quicker line. */
    @Test
    fun `whoever is out of the station before the ride should be there is on the last walk`() {
        val guided = GuidedInTown(trip(withTimes, lastWalk), RIDE)

        guided.move(METERS_PER_SECOND_ON_FOOT, at(10_200, 0), at(10_300, 200))

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
    }

    @Test
    fun `without a position the clock ends a ride whose times hold`() {
        val guided = GuidedInTown(trip(withTimes, lastWalk), RIDE)

        assertEquals(RIDE, guided.waitUntil(ARRIVAL - 5_000L).progress.legIndex)
        assertEquals(LAST_WALK, guided.waitUntil(ARRIVAL + 5_000L).progress.legIndex)
    }
}
