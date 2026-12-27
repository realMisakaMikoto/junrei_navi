package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Town.ARRIVAL
import cn.anitabi.navigator.core.navigation.Town.DEPARTURE
import cn.anitabi.navigator.core.navigation.Town.LAST_WALK
import cn.anitabi.navigator.core.navigation.Town.METERS_PER_SECOND_ON_FOOT
import cn.anitabi.navigator.core.navigation.Town.RIDE
import cn.anitabi.navigator.core.navigation.Town.WALK_TO_IT
import cn.anitabi.navigator.core.navigation.Town.at
import cn.anitabi.navigator.core.navigation.Town.leg
import cn.anitabi.navigator.core.navigation.Town.station
import cn.anitabi.navigator.core.navigation.Town.trip
import cn.anitabi.navigator.core.navigation.Town.withTimes
import cn.anitabi.navigator.core.navigation.Town.withoutTimes
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Buses are late, drive past the place before their stop and wait at the lights beside it, and people come another way than planned. */
class RidesOffScheduleTest {
    private val beforeTheStop = at(9_700, 20)
    private val beforeTheLastStopButOne = at(9_400, 40)

    @Test
    fun `a late bus is under way until it gets there, and nobody in it is at the place it passes`() {
        val secondsForTheRest = (3_000 / BUS).toLong()
        val guided = GuidedInTown(trip(withTimes, backTo(beforeTheStop)), RIDE, startsAt = ARRIVAL + 60_000L - secondsForTheRest * 1_000L)

        guided.move(BUS, at(7_000, 0), at(9_840, 0))
        assertEquals("a minute late", RIDE, guided.engine.progress.legIndex)
        guided.move(BUS, at(9_860, 0), station)
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)

        guided.walkBackTo(beforeTheStop)
        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `whoever got off a late bus on the way is led on by the clock`() {
        val guided = GuidedInTown(trip(withTimes, backTo(beforeTheStop)), RIDE, startsAt = ARRIVAL - 60_000L)

        guided.move(BUS, at(8_200, 0), at(9_000, 0))
        guided.stand(at(9_000, 12), seconds = 60)
        assertEquals("it could be waiting at the lights", RIDE, guided.engine.progress.legIndex)
        guided.stand(at(9_000, 12), seconds = 75)

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
    }

    /** Without times a ride is over as soon as it gets near its station, and the place can lie before that. */
    @Test
    fun `a bus without times passes the place as well`() {
        val place = at(9_900, 20)
        val guided = GuidedInTown(trip(withoutTimes, backTo(place)), RIDE)

        guided.move(BUS, at(8_000, 0), station)
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)

        guided.walkBackTo(place)
        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `whoever got off a stop early is seen at a place beside the line`() {
        val guided = GuidedInTown(trip(withoutTimes, backTo(beforeTheLastStopButOne)), RIDE)

        guided.move(BUS, at(8_000, 0), at(9_300, 0))
        guided.move(METERS_PER_SECOND_ON_FOOT, at(9_300, 12), beforeTheLastStopButOne)
        guided.stand(beforeTheLastStopButOne, seconds = 70)

        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `a bus that waits at the lights beside the place is still the bus`() {
        val guided = GuidedInTown(trip(withoutTimes, backTo(beforeTheLastStopButOne)), RIDE)

        guided.move(BUS, at(8_000, 0), at(9_400, 0))
        guided.stand(at(9_400, 0), seconds = 75)
        guided.move(BUS, at(9_400, 0), at(9_700, 0))

        assertEquals(RIDE, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    /** Under the roof of a station, or indoors at once: the last exact positions were those of the bus rolling in. */
    @Test
    fun `whoever rides to the very place has been there, whatever is seen of them after that`() {
        val place = at(9_985, 15)
        val toItsStop = trip(withoutTimes, backTo(place))
        val ways = mapOf(
            "a ride without times" to toItsStop,
            "a ride" to trip(withTimes, backTo(place)),
            "a ride that ends there" to toItsStop.endingWith(leg(listOf(at(0, 0), place)).copy(mode = TravelMode.TRANSIT, transit = withoutTimes)),
            "a taxi" to toItsStop.endingWith(leg(listOf(at(0, 0), place)).copy(mode = TravelMode.DRIVE)),
        )
        val afterwards = mapOf<String, GuidedInTown.() -> Unit>(
            "only roughly" to { stand(station, seconds = 25, accuracyMeters = 70.0) },
            "not at all" to { waitUntil(ARRIVAL + 25_000L) },
            "walking on at once" to { move(METERS_PER_SECOND_ON_FOOT, station, at(10_000, 12), at(10_200, 12)) },
        )
        for ((case, goOn) in afterwards) for ((way, trip) in ways) {
            val guided = GuidedInTown(trip, RIDE, startsAt = ARRIVAL - (2_000 / BUS).toLong() * 1_000L)

            guided.move(BUS, at(8_000, 0), at(9_900, 0))
            assertEquals("$way: not yet", emptySet<String>(), guided.engine.progress.completedPointIds)
            guided.move(BUS, at(9_910, 0), station)
            guided.goOn()

            assertEquals("$way, then $case", setOf("b"), guided.engine.progress.completedPointIds)
        }
    }

    /** The last exact position was half a kilometre before it, and those that follow only tell the station. */
    @Test
    fun `a ride on time is over at a station under a roof`() {
        val guided = GuidedInTown(trip(withTimes, backTo(at(9_900, 90))), RIDE, startsAt = ARRIVAL - (2_500 / BUS).toLong() * 1_000L)

        guided.move(BUS, at(7_500, 0), at(9_500, 0))
        guided.move(BUS, at(9_500, 0), station, roughEvery = 1)
        guided.stand(station, seconds = 8, accuracyMeters = 90.0)

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `a bus that stops well behind the place it passed has not brought anybody there`() {
        val place = at(9_920, 20)
        val guided = GuidedInTown(trip(withoutTimes, backTo(place)), RIDE)

        guided.move(BUS, at(8_000, 0), station)
        guided.stand(station, seconds = 25)
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)

        guided.walkBackTo(place)
        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `a round trip whose bus passes the start before its stop is finished after the walk back`() {
        val start = at(9_900, 20)
        val wayBack = trip(withoutTimes, backTo(start)).let { trip ->
            trip.copy(endPolicy = EndPolicy.RETURN_TO_START, initialStart = start, legs = trip.legs.map { it.copy(destinationPointId = null) })
        }
        val guided = GuidedInTown(wayBack, RIDE)

        guided.move(BUS, at(8_000, 0), station)
        assertEquals(NavigationState.NAVIGATING, guided.engine.progress.state)

        guided.walkBackTo(start)
        assertEquals(NavigationState.COMPLETED, guided.engine.progress.state)
    }

    /** Its times are past by then, so nothing but what was seen of it says that it is still on its way. */
    @Test
    fun `a late bus goes on when the later places are changed in it`() {
        val guided = GuidedInTown(trip(withTimes, backTo(beforeTheStop)), RIDE, startsAt = ARRIVAL - 60_000L)
        guided.move(BUS, at(7_000, 0), at(8_500, 0))
        assertEquals(RIDE, guided.engine.progress.legIndex)

        val changed = guided.changeLaterPlaces().progress
        assertEquals(RIDE to NavigationState.NAVIGATING, changed.legIndex to changed.state)
        guided.move(BUS, at(8_510, 0), at(9_840, 0))
        assertEquals(RIDE, guided.engine.progress.legIndex)
        guided.move(BUS, at(9_860, 0), station)
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
    }

    /** Away from the station and faster than on foot: that looks like a ride, long before the planned one leaves. */
    @Test
    fun `whoever drives to the place before the ride leaves is seen there`() {
        val leftAt = DEPARTURE - 1_500_000L
        val guided = GuidedInTown(trip(withTimes, backTo(beforeTheLastStopButOne)), WALK_TO_IT, startsAt = leftAt)

        guided.stand(at(0, 0), seconds = 30)
        val seen = guided.move(BUS, at(0, 0), beforeTheLastStopButOne)
        guided.stand(beforeTheLastStopButOne, seconds = 100)

        assertTrue("not in passing", seen.all { it.progress.completedPointIds.isEmpty() })
        assertEquals(setOf("b"), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `whoever came another way is seen at the place, also when the phone says only now and then where it is`() {
        for (everySeconds in listOf(12, 20, 28)) {
            val guided = GuidedInTown(trip(withoutTimes, backTo(beforeTheLastStopButOne)), WALK_TO_IT)

            guided.standSeldomSeen(at(-300, 0), times = 2, everySeconds)
            guided.standSeldomSeen(beforeTheLastStopButOne, times = 1 + 120 / everySeconds, everySeconds)

            assertEquals("every $everySeconds s", setOf("b"), guided.engine.progress.completedPointIds)
        }
    }

    /** With the train before, or in a taxi to the station. The ride they do not need is still to leave. */
    @Test
    fun `whoever walks to the place before the ride leaves is led there`() {
        val guided = GuidedInTown(trip(withTimes, backTo(beforeTheStop)), WALK_TO_IT, startsAt = DEPARTURE - 600_000L)

        guided.stand(station, seconds = 5)
        assertEquals("they can still be about to take it", WALK_TO_IT, guided.engine.progress.legIndex)
        guided.move(METERS_PER_SECOND_ON_FOOT, station, at(10_000, 12), at(9_800, 12))

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    /** They get to every station before the times of the planned one, so the clock can not tell them where to get off. */
    @Test
    fun `whoever takes the train before the planned one is told in time to get off`() {
        val guided = GuidedInTown(trip(withTimes, backTo(at(9_900, 90))), WALK_TO_IT, startsAt = DEPARTURE - 420_000L)

        guided.stand(at(0, 0), seconds = 30)
        val aboard = guided.move(TRAIN, at(0, 0), at(9_800, 0)).last()
        assertEquals("200 m before it", RIDE, aboard.progress.legIndex)
        assertTrue("the times of the planned one tell nothing of them", aboard.isOnEarlierRide)
        assertFalse("and a later ride can still be caught", aboard.hasOldTimes)
        val arriving = guided.seenAt(at(9_890, 0))
        assertEquals(NavigationState.ARRIVING, arriving.progress.state)
        assertTrue("until it ends", arriving.isOnEarlierRide)
        val underWay = guided.move(TRAIN, at(9_890, 0), at(9_940, 0))

        assertTrue("the ride ends as one, with its hint", underWay.any { it.progress.legIndex == RIDE && it.progress.state == NavigationState.NEXT_STOP })
        assertFalse("the way after it has nothing to do with that", underWay.any { it.isOnEarlierRide })
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `that holds as well when the later places are changed on the way`() {
        val guided = GuidedInTown(trip(withTimes, backTo(at(9_900, 90))), WALK_TO_IT, startsAt = DEPARTURE - 420_000L)

        guided.stand(at(0, 0), seconds = 30)
        guided.move(TRAIN, at(0, 0), at(5_000, 0))
        assertTrue(guided.changeLaterPlaces().isOnEarlierRide)
        guided.move(TRAIN, at(5_000, 0), at(9_940, 0))

        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
    }

    /** The next position comes some seconds after the change, and the ride leaves before that. */
    @Test
    fun `a ride begins on time right after the later places were changed at its station`() {
        val guided = GuidedInTown(trip(withTimes, backTo(at(9_900, 90))), WALK_TO_IT, startsAt = DEPARTURE - 20_000L)

        guided.stand(at(0, 100), seconds = 15)
        assertEquals("at another end of the station", WALK_TO_IT, guided.changeLaterPlaces().progress.legIndex)

        assertEquals(RIDE, guided.waitUntil(DEPARTURE + 5_000L).progress.legIndex)
    }

    @Test
    fun `a late train that makes up time is still the planned one`() {
        val late = withTimes.copy(
            departureTime = Instant.ofEpochMilli(DEPARTURE + 300_000L).toString(),
            scheduledDepartureTime = Instant.ofEpochMilli(DEPARTURE).toString(),
            realtime = true,
        )
        val guided = GuidedInTown(trip(late, backTo(at(9_900, 90))), WALK_TO_IT, startsAt = DEPARTURE + 5_000L)

        guided.stand(at(0, 0), seconds = 30)
        val aboard = guided.move(TRAIN, at(0, 0), at(5_000, 0)).last()

        assertEquals(RIDE, aboard.progress.legIndex)
        assertFalse(aboard.isOnEarlierRide)
    }

    /** AMap names one train of the day, whenever the user goes. */
    @Test
    fun `nobody is on an earlier train than one that is only an example`() {
        val example = withoutTimes.copy(
            scheduledDepartureTime = Instant.ofEpochMilli(DEPARTURE + 6 * 3_600_000L).toString(),
            scheduledArrivalTime = Instant.ofEpochMilli(ARRIVAL + 6 * 3_600_000L).toString(),
        )
        val guided = GuidedInTown(trip(example, backTo(at(9_900, 90))), RIDE)

        assertFalse(guided.move(TRAIN, at(0, 0), at(5_000, 0)).any { it.isOnEarlierRide || it.hasOldTimes })
        guided.move(TRAIN, at(5_000, 0), station)
        assertEquals("it ends where the user is", LAST_WALK, guided.engine.progress.legIndex)
    }

    @Test
    fun `whoever is on the planned train is told by the clock as before`() {
        val guided = GuidedInTown(trip(withTimes, backTo(at(9_900, 90))), WALK_TO_IT, startsAt = DEPARTURE - 45_000L)

        guided.stand(at(0, 0), seconds = 30)
        val aboard = guided.move(TRAIN, at(0, 0), at(9_940, 0)).last()
        assertEquals(RIDE, aboard.progress.legIndex)
        assertFalse(aboard.isOnEarlierRide)

        assertEquals(LAST_WALK, guided.waitUntil(ARRIVAL + 5_000L).progress.legIndex)
    }

    /** From the station back along the pavement of the street the bus came by. */
    private fun backTo(place: GeoPoint): List<GeoPoint> = listOf(station, at(10_000, 12), GeoPoint(place.latitude, at(0, 12).longitude), place)

    /** This trip when its ride is [last] and leads to the place itself. */
    private fun TourPlan.endingWith(last: TourLeg) = copy(legs = legs.take(RIDE) + last.copy(destinationPointId = "b"))

    private fun GuidedInTown.walkBackTo(place: GeoPoint) {
        stand(station, seconds = 8)
        move(METERS_PER_SECOND_ON_FOOT, *backTo(place).toTypedArray())
        stand(place, seconds = 2)
    }

    private companion object {
        const val BUS = 9.0
        const val TRAIN = 14.0
    }
}
