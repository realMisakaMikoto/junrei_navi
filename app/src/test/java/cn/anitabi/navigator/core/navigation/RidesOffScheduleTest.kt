package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.navigation.Town.ARRIVAL
import cn.anitabi.navigator.core.navigation.Town.DEPARTURE
import cn.anitabi.navigator.core.navigation.Town.LAST_WALK
import cn.anitabi.navigator.core.navigation.Town.METERS_PER_SECOND_ON_FOOT
import cn.anitabi.navigator.core.navigation.Town.RIDE
import cn.anitabi.navigator.core.navigation.Town.WALK_TO_IT
import cn.anitabi.navigator.core.navigation.Town.at
import cn.anitabi.navigator.core.navigation.Town.station
import cn.anitabi.navigator.core.navigation.Town.trip
import cn.anitabi.navigator.core.navigation.Town.withTimes
import cn.anitabi.navigator.core.navigation.Town.withoutTimes
import org.junit.Assert.assertEquals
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
        guided.move(TRAIN, at(0, 0), at(9_800, 0))
        assertEquals("200 m before it", RIDE, guided.engine.progress.legIndex)
        val underWay = guided.move(TRAIN, at(9_810, 0), at(9_940, 0)).map { it.progress }

        assertTrue("the ride ends as one, with its hint", underWay.any { it.legIndex == RIDE && it.state == NavigationState.NEXT_STOP })
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `whoever is on the planned train is told by the clock as before`() {
        val guided = GuidedInTown(trip(withTimes, backTo(at(9_900, 90))), WALK_TO_IT, startsAt = DEPARTURE - 45_000L)

        guided.stand(at(0, 0), seconds = 30)
        guided.move(TRAIN, at(0, 0), at(9_940, 0))
        assertEquals(RIDE, guided.engine.progress.legIndex)

        assertEquals(LAST_WALK, guided.waitUntil(ARRIVAL + 5_000L).progress.legIndex)
    }

    /** From the station back along the pavement of the street the bus came by. */
    private fun backTo(place: GeoPoint): List<GeoPoint> = listOf(station, at(10_000, 12), GeoPoint(place.latitude, at(0, 12).longitude), place)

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
