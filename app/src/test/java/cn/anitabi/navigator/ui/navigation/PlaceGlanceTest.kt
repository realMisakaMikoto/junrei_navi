package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The large figures on the card: how far the next place is, and when the user gets there. */
class PlaceGlanceTest {
    private val fixtures = NavigationFixtures
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val atHome = PlaceClock(tokyo) { tokyo }
    private val phoneInChina = PlaceClock(tokyo) { ZoneId.of("Asia/Shanghai") }
    private val now = Instant.parse("2026-12-22T05:40:00Z")
    private val timed = TransitLegDetails(
        vehicleMode = "SUBWAY", line = "丸之内线",
        departureTime = "2026-12-22T14:56:00+09:00", arrivalTime = "2026-12-22T15:10:00+09:00",
    )

    @Test
    fun `the arrival is by the clock of the places`() {
        val walk = fixtures.plan(legs = listOf(fixtures.walk(650.0, 540.0, to = fixtures.a), fixtures.walk(280.0, 230.0, to = fixtures.b)))
        val glance = glance(walk, onTheWay(walk, meters = 930.0))

        assertEquals(PlaceGlance(650.0, 540.0), glance)
        assertEquals("14:49", glance.arrival(atHome, now))
        assertEquals("当地时间 14:49", glance.arrival(phoneInChina, now))
    }

    @Test
    fun `an arrival past midnight says the day at the places`() {
        val walk = fixtures.plan(legs = listOf(fixtures.walk(650.0, 540.0, to = fixtures.a)))
        val glance = glance(walk, onTheWay(walk, meters = 650.0))

        val lateInTokyo = Instant.parse("2026-12-22T14:55:00Z")
        assertEquals("明天 00:04", glance.arrival(atHome, lateInTokyo))
        assertEquals("in China it is still today", "当地时间 明天 00:04", glance.arrival(phoneInChina, lateInTokyo))
        assertEquals("the new day has begun there", "当地时间 00:14", glance.arrival(phoneInChina, lateInTokyo.plusSeconds(600)))
    }

    @Test
    fun `a transit trip counts the wait, the ride and the walk after it`() {
        val plan = tripWith(timed)
        val onFoot = glance(plan, onTheWay(plan, meters = 8_600.0))

        assertEquals("all the way to the place", 8_600.0, requireNotNull(onFoot.distanceMeters), 0.1)
        assertEquals("15:14", onFoot.arrival(atHome, now))
        assertEquals(34 * 60.0, requireNotNull(onFoot.secondsLeft), 0.1)

        val riding = onTheWay(plan, meters = 4_300.0, legIndex = 1)
        assertEquals("15:14", glance(plan, riding, at = "2026-12-22T06:00:00Z").arrival(atHome, Instant.parse("2026-12-22T06:00:00Z")))
        assertEquals("the walk after it goes by its own length", 240.0, glance(plan, onTheWay(plan, 300.0, legIndex = 2)).secondsLeft)
    }

    @Test
    fun `a ride that left without the user or does not run has no arrival`() {
        val plan = tripWith(timed)
        val missed = glance(plan, onTheWay(plan, meters = 8_600.0), at = "2026-12-22T05:56:01Z")
        assertNull(missed.secondsLeft)
        assertNull(missed.arrival(atHome, now))
        assertEquals(8_600.0, requireNotNull(missed.distanceMeters), 0.1)

        val cancelled = tripWith(timed.copy(cancelled = true))
        assertNull(glance(cancelled, onTheWay(cancelled, meters = 8_600.0)).secondsLeft)
    }

    @Test
    fun `a train that is late still has the walk after it`() {
        val plan = tripWith(timed)
        val late = onTheWay(plan, meters = 1_300.0, legIndex = 1)
        assertEquals(240.0, glance(plan, late, at = "2026-12-22T06:13:00Z").secondsLeft)

        val endsAtThePlace = fixtures.transitPlan(fixtures.ride(timed, 8_000.0).copy(destinationPointId = fixtures.a.id))
        assertNull(glance(endsAtThePlace, onTheWay(endsAtThePlace, 900.0), at = "2026-12-22T06:13:00Z").secondsLeft)
    }

    /** They wait for a later one, or sit in it, and nobody knows when that gets there. */
    @Test
    fun `whoever has missed the ride under way is promised no arrival by it`() {
        val plan = tripWith(timed)
        val waiting = onTheWay(plan, meters = 4_300.0, legIndex = 1).copy(hasOldTimes = true)
        listOf("2026-12-22T05:57:00Z", "2026-12-22T06:09:00Z", "2026-12-22T06:25:00Z").forEach { at ->
            val seen = glance(plan, waiting, at)
            assertNull(at, seen.secondsLeft)
            assertEquals(at, 4_300.0, requireNotNull(seen.distanceMeters), 0.1)
        }
        assertEquals("one that can still be caught holds", "15:14", glance(plan, waiting).arrival(atHome, now))
    }

    /** They get there before the planned one does. What they change to after it goes at its own times. */
    @Test
    fun `whoever sits in an earlier ride is promised no arrival by the planned one`() {
        val plan = tripWith(timed)
        val aboard = onTheWay(plan, meters = 4_300.0, legIndex = 1).copy(isOnEarlierRide = true)
        val seen = glance(plan, aboard)
        assertNull(seen.secondsLeft)
        assertEquals(4_300.0, requireNotNull(seen.distanceMeters), 0.1)

        val later = timed.copy(departureTime = "2026-12-22T15:20:00+09:00", arrivalTime = "2026-12-22T15:40:00+09:00")
        val withAChange = fixtures.transitPlan(fixtures.ride(timed, 4_000.0), fixtures.ride(later, 5_000.0), fixtures.walk(300.0, 240.0, to = fixtures.a))
        val beforeTheChange = onTheWay(withAChange, meters = 9_300.0, legIndex = 0).copy(isOnEarlierRide = true)
        assertEquals(
            glance(withAChange, beforeTheChange.copy(isOnEarlierRide = false)).arrival(atHome, now),
            requireNotNull(glance(withAChange, beforeTheChange).arrival(atHome, now)),
        )
    }

    @Test
    fun `without a timetable the time is only the length of the way`() {
        val plan = tripWith(TransitLegDetails(vehicleMode = "SUBWAY", line = "地铁2号线"))
        val onFoot = glance(plan, onTheWay(plan, meters = 8_600.0))

        assertEquals(PlaceGlance(8_600.0, 290.0 + 840.0 + 240.0, isExact = false), onFoot)
        assertNull("nobody knows how long the wait is", onFoot.arrival(atHome, now))
        assertNull(glance(plan, onTheWay(plan, meters = 4_300.0, legIndex = 1)).secondsLeft)
        val unnamed = tripWith(null)
        assertNull("a ride nobody describes", glance(unnamed, onTheWay(unnamed, meters = 4_300.0, legIndex = 1)).secondsLeft)
    }

    /** Some services do not say how long a ride is. The walks alone are not the way to the place. */
    @Test
    fun `without the length of a ride the timetable still says when the user gets there`() {
        val plan = tripWith(timed, meters = 0.0)
        val onFoot = glance(plan, onTheWay(plan, meters = 600.0))
        assertEquals(PlaceGlance(null, 34 * 60.0), onFoot)
        assertEquals("15:14", onFoot.arrival(atHome, now))

        // With no position on the ride nothing is left of it either.
        val riding = onTheWay(plan, meters = 300.0, legIndex = 1)
        assertEquals(PlaceGlance(null, 34 * 60.0), glance(plan, riding))
        assertFalse("the header has the arrival, not the status line", headerSaysStatus(plan, riding, now))
        assertFalse(rideNamesItsClock(plan, riding, phoneInChina, now))
        assertEquals("the walk after it has its length", 300.0, glance(plan, onTheWay(plan, 300.0, legIndex = 2)).distanceMeters)

        val untimed = tripWith(TransitLegDetails(vehicleMode = "SUBWAY"), meters = 0.0)
        assertEquals(PlaceGlance(null, 290.0 + 840.0 + 240.0, isExact = false), glance(untimed, onTheWay(untimed, meters = 600.0)))
        val nothingToTell = onTheWay(untimed, meters = 300.0, legIndex = 1)
        assertNull(placeGlance(untimed, nothingToTell, now))
        assertTrue(headerSaysStatus(untimed, nothingToTell, now))
    }

    @Test
    fun `a trip that only gets ready does not tell an arrival by the timetable it had`() {
        val plan = tripWith(timed)
        val gettingReady = onTheWay(plan, meters = 0.0).copy(isRunning = false, isPreparing = true)
        assertNull(placeGlance(plan, gettingReady, now))
    }

    @Test
    fun `the times of a ride are named only where the header does not do it`() {
        val plan = tripWith(timed)
        val onFoot = onTheWay(plan, meters = 8_600.0)
        fun isNamed(state: NavigationRuntimeState, clock: PlaceClock = phoneInChina, at: Instant = now) =
            rideNamesItsClock(plan, state, clock, at)

        assertFalse("the arrival above says it", isNamed(onFoot))
        assertTrue("no arrival above once the ride has left", isNamed(onFoot, at = Instant.parse("2026-12-22T05:57:00Z")))
        assertTrue("a trip that waits has no arrival above", isNamed(onFoot.copy(isRunning = false)))
        assertFalse("the phone shows the same time", isNamed(onFoot.copy(isRunning = false), clock = atHome))
    }

    private fun tripWith(ride: TransitLegDetails?, meters: Double = 8_000.0): TourPlan = fixtures.transitPlan(
        fixtures.walk(300.0, 290.0), fixtures.ride(ride, meters, 840.0), fixtures.walk(300.0, 240.0, to = fixtures.a),
    )

    private fun onTheWay(plan: TourPlan, meters: Double, legIndex: Int = 0): NavigationRuntimeState =
        fixtures.running(plan, NavigationState.NAVIGATING, legIndex).copy(remainingDistanceMeters = meters)

    private fun glance(plan: TourPlan, state: NavigationRuntimeState, at: String = now.toString()): PlaceGlance =
        requireNotNull(placeGlance(plan, state, Instant.parse(at)))
}
