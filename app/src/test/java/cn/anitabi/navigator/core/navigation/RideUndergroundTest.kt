package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.navigation.Town.DEPARTURE
import cn.anitabi.navigator.core.navigation.Town.ARRIVAL
import cn.anitabi.navigator.core.navigation.Town.LAST_WALK
import cn.anitabi.navigator.core.navigation.Town.RIDE
import cn.anitabi.navigator.core.navigation.Town.WALK_TO_IT
import cn.anitabi.navigator.core.navigation.Town.at
import cn.anitabi.navigator.core.navigation.Town.station
import cn.anitabi.navigator.core.navigation.Town.trip
import cn.anitabi.navigator.core.navigation.Town.withTimes
import cn.anitabi.navigator.core.navigation.Town.withoutTimes
import cn.anitabi.navigator.core.routing.TourOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A metro without a timetable: a position comes every twenty seconds, and is off by more than the size of a station. */
class RideUndergroundTest {
    private val goal = listOf(station, at(10_000, 400))
    private var now = DEPARTURE

    private fun engine(times: Boolean = false, legIndex: Int = RIDE) = NavigationEngine(
        trip(if (times) withTimes else withoutTimes, goal),
        NavigationProgress(
            "tour", legIndex, state = NavigationState.NAVIGATING,
        ),
    ).also { it.onLocation(at(0, 0), now, accuracyMeters = 10.0) }

    /** Twenty seconds go by, and then the phone says where it is. */
    private fun NavigationEngine.later(north: Int, east: Int = 0, accuracy: Double = 178.0): NavigationUpdate {
        repeat(20) { now += 1_000L; onTick(now) }
        return onLocation(at(north, east), now, accuracy)
    }

    private fun assertNear(north: Int, update: NavigationUpdate) =
        assertEquals(0.0, TourOptimizer.haversineMeters(at(north, 0), requireNotNull(update.currentLocation)), 5.0)

    @Test
    fun `rough positions move the user along the line and shorten what is left`() {
        val engine = engine()
        var left = Double.POSITIVE_INFINITY
        for (north in 300..9_000 step 300) {
            val update = engine.later(north, east = 120)
            assertNear(north, update)
            assertFalse(update.isLocationStale)
            assertTrue(update.remainingDistanceMeters < left)
            left = update.remainingDistanceMeters
            assertEquals(north.toDouble(), requireNotNull(update.routePosition).alongMeters, 20.0)
        }
        assertEquals(RIDE, engine.progress.legIndex)
    }

    @Test
    fun `a position good enough to tell the station shortens what is left as well`() {
        val update = engine().later(2_000, accuracy = 100.0)

        assertEquals(2_000.0, requireNotNull(update.routePosition).alongMeters, 20.0)
        assertEquals(8_400.0, update.remainingDistanceMeters, 40.0)
    }

    @Test
    fun `positions that can not come from the ride change nothing`() {
        for ((case, fix) in mapOf(
            "too rough" to Triple(900, 0, 600.0),
            "beside the line" to Triple(900, 400, 178.0),
            "faster than any train" to Triple(9_000, 0, 178.0),
            "no accuracy" to Triple(900, 0, Double.POSITIVE_INFINITY),
        )) {
            now = DEPARTURE
            val engine = engine()
            val before = engine.later(600)
            val update = engine.later(fix.first, fix.second, fix.third)
            assertNull(case, update.currentLocation)
            assertEquals(case, before.remainingDistanceMeters, update.remainingDistanceMeters, 0.0)
        }
    }

    @Test
    fun `the ride does not go back, unless two positions in a row say it never was so far`() {
        val engine = engine()
        engine.later(1_500)
        engine.later(3_000)
        assertNear(3_000, engine.later(2_800))
        assertNear(3_000, engine.later(2_000))
        assertNear(3_100, engine.later(3_100))
        assertNear(3_100, engine.later(2_000))
        assertNear(2_100, engine.later(2_100))
    }

    /** The last exact position belongs to the walk to the station, as nearly always underground. */
    @Test
    fun `the first rough position aboard can not be further than a train has come`() {
        fun boarded() = engine(legIndex = WALK_TO_IT).also { engine ->
            engine.manualArrival()
            while (engine.progress.legIndex != RIDE || engine.progress.state != NavigationState.NAVIGATING) { now += 1_000L; engine.onTick(now) }
        }

        assertNull(boarded().later(9_000).currentLocation)
        assertNear(400, boarded().later(400))
    }

    @Test
    fun `a change of the later places keeps the user where they were seen`() {
        val before = engine().also { it.later(1_500) }
        val after = NavigationEngine(trip(withoutTimes, goal), before.progress).also { it.takeOverFrom(before) }

        val update = after.onTick(now)

        assertEquals(1_500.0, requireNotNull(update.routePosition).alongMeters, 5.0)
        assertFalse(update.isLocationStale)
    }

    @Test
    fun `an exact position counts for more than the rough ones before it`() {
        val engine = engine()
        engine.later(1_500)
        engine.later(3_000)

        val update = engine.later(2_500, accuracy = 10.0)

        assertNear(2_500, update)
        assertEquals(2_500.0, requireNotNull(update.routePosition).alongMeters, 5.0)
    }

    @Test
    fun `nobody has arrived because of rough positions around the last station`() {
        val engine = engine()
        for (north in 500..10_000 step 500) engine.later(north)
        repeat(30) { assertEquals("a station and the walk are left", 550.0, engine.later(10_000).remainingDistanceMeters, 5.0) }

        assertEquals(RIDE, engine.progress.legIndex)
        assertEquals(emptySet<String>(), engine.progress.completedPointIds)
    }

    /** What is shown is renewed, and still the timetable leads on: no such position may hold it up. */
    @Test
    fun `a ride with times ends by them although rough positions come in`() {
        val engine = engine(times = true)
        var update = engine.later(200)
        while (now < ARRIVAL - 40_000L) update = engine.later(((now - DEPARTURE) / 125).toInt())
        assertFalse(update.isLocationStale)
        assertTrue(update.isLocationLost)
        assertEquals(RIDE, engine.progress.legIndex)

        repeat(4) { engine.later(9_500) }

        assertEquals(LAST_WALK, engine.progress.legIndex)
    }

    @Test
    fun `on foot such a position is still of no use`() {
        val engine = NavigationEngine(
            trip(withoutTimes, goal),
            NavigationProgress(
                "tour", LAST_WALK, state = NavigationState.NAVIGATING,
            ),
        )
        engine.onLocation(at(10_000, 100), now, accuracyMeters = 10.0)
        var update = engine.later(10_000, 200)
        assertNull(update.currentLocation)
        update = engine.later(10_000, 200)
        assertTrue(update.isLocationStale)
    }

    @Test
    fun `without any position the shown one is old after a while`() {
        val engine = engine()
        engine.later(600)
        repeat(31) { now += 1_000L; engine.onTick(now) }
        assertTrue(engine.onTick(now).isLocationStale)
    }
}
