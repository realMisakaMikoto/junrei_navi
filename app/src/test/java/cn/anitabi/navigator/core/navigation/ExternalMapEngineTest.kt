package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arrival rules are those of v0.3.1: 15 seconds in total within 80 metres, with good fixes. */
class ExternalMapEngineTest {
    @Test
    fun `fifteen seconds near the stop suggest an arrival and the band around it only pauses the count`() {
        val plan = plan(stops = 1)
        val engine = ExternalMapEngine(plan)
        var state = engine.start(initial(plan))

        state = engine.near(state, metres = 79.0, at = 0L)
        state = engine.near(state, metres = 79.0, at = 5_000L)
        state = engine.near(state, metres = 100.0, at = 8_000L)
        assertEquals(5_000L, state.arrival.nearMillis)

        state = engine.near(state, metres = 79.0, at = 13_000L)
        state = engine.near(state, metres = 79.0, at = 18_000L)
        assertEquals(NavigationState.NAVIGATING, state.progress.state)
        state = engine.near(state, metres = 79.0, at = 23_000L)

        assertEquals(NavigationState.ARRIVING, state.progress.state)
        assertEquals(NavigationState.ARRIVING, engine.onTick(state, 500_000L, 500_000L).progress.state)
    }

    @Test
    fun `rough fixes never count and five seconds without a good one start the count again`() {
        val plan = plan(stops = 1)
        val engine = ExternalMapEngine(plan)
        var state = engine.start(initial(plan))
        state = engine.near(state, metres = 10.0, at = 0L)
        state = engine.near(state, metres = 10.0, at = 5_000L)
        state = engine.near(state, metres = 10.0, at = 7_000L, accuracy = 50.1)
        assertEquals(5_000L, state.arrival.nearMillis)

        assertEquals(5_000L, engine.onTick(state, 0L, 10_000L).arrival.nearMillis)
        assertEquals(0L, engine.onTick(state, 0L, 10_001L).arrival.nearMillis)
    }

    @Test
    fun `leaving the wider circle starts the count again and still measures the distance`() {
        val plan = plan(stops = 1)
        val engine = ExternalMapEngine(plan)
        var state = engine.start(initial(plan))
        state = engine.near(state, metres = 20.0, at = 0L)
        state = engine.near(state, metres = 20.0, at = 5_000L)

        state = engine.near(state, metres = 121.0, at = 8_000L)

        assertEquals(0L, state.arrival.nearMillis)
        assertEquals(121.0, requireNotNull(state.targetDistanceMeters), 0.01)
    }

    /** The map does not show such a position either, and the arrival check never counts it. */
    @Test
    fun `a fix that is good for nothing tells no distance`() {
        val plan = plan(stops = 1)
        val engine = ExternalMapEngine(plan)
        val started = engine.start(initial(plan))
        assertNull(engine.near(started, metres = 3_000.0, at = 0L, accuracy = 3_500.0).targetDistanceMeters)

        val measured = engine.near(started, metres = 200.0, at = 0L, accuracy = STATION_FIX_ACCURACY_METERS)
        val later = engine.near(measured, metres = 3_000.0, at = 1_000L, accuracy = 3_500.0)

        assertEquals(200.0, requireNotNull(measured.targetDistanceMeters), 0.01)
        assertEquals(200.0, requireNotNull(later.targetDistanceMeters), 0.01)
    }

    @Test
    fun `an arrival is only early while nothing suggests it and it starts the stay`() {
        val plan = plan(stops = 2, dwellMinutes = 2)
        val engine = ExternalMapEngine(plan)
        val state = engine.start(initial(plan))
        assertTrue(engine.isArrivalEarly(state))

        val staying = engine.confirmArrival(state, nowEpochMillis = 1_000L)

        assertFalse(engine.isArrivalEarly(staying))
        assertEquals(NavigationState.DWELLING, staying.progress.state)
        assertEquals(setOf("point-0"), staying.progress.completedPointIds)
        assertEquals(121_000L, staying.progress.dwellingUntilEpochMillis)
        assertEquals(NavigationState.DWELLING, engine.onTick(staying, 120_999L, 0L).progress.state)
        assertEquals(NavigationState.NEXT_STOP, engine.onTick(staying, 121_000L, 0L).progress.state)
    }

    @Test
    fun `the next leg starts on request both during the stay and after it`() {
        val plan = plan(stops = 2, dwellMinutes = 1)
        val engine = ExternalMapEngine(plan)
        val staying = engine.confirmArrival(engine.start(initial(plan)), nowEpochMillis = 0L)
        val stayed = engine.onTick(staying, 60_000L, 0L)

        for (state in listOf(staying, stayed)) {
            val next = engine.startNextLeg(state)
            assertEquals(NavigationState.NAVIGATING, next.progress.state)
            assertEquals(1, next.progress.legIndex)
            assertNull(next.progress.dwellingUntilEpochMillis)
            assertNull(next.targetDistanceMeters)
        }
    }

    @Test
    fun `the trip is over after the last stay`() {
        val plan = plan(stops = 1, dwellMinutes = 1)
        val engine = ExternalMapEngine(plan)
        val staying = engine.confirmArrival(engine.start(initial(plan)), nowEpochMillis = 0L)

        assertEquals(NavigationState.COMPLETED, engine.onTick(staying, 60_000L, 0L).progress.state)
        assertEquals(NavigationState.COMPLETED, engine.startNextLeg(staying).progress.state)
    }

    @Test
    fun `being back at the start ends a round trip without a stay`() {
        val plan = plan(stops = 1, endPolicy = EndPolicy.RETURN_TO_START)
        val engine = ExternalMapEngine(plan)
        assertEquals(2, plan.legs.size)
        val onTheWayBack = engine.startNextLeg(engine.confirmArrival(engine.start(initial(plan)), 0L))

        val done = engine.confirmArrival(onTheWayBack, 0L)

        assertEquals(NavigationState.COMPLETED, done.progress.state)
        assertEquals(setOf("point-0"), done.progress.completedPointIds)
    }

    @Test
    fun `a pause stops everything and gives the rest of the stay back`() {
        val plan = plan(stops = 1, dwellMinutes = 1)
        val engine = ExternalMapEngine(plan)
        val staying = engine.confirmArrival(engine.start(initial(plan)), nowEpochMillis = 1_000L)

        val paused = engine.pause(staying, nowEpochMillis = 11_000L)
        assertTrue(paused.progress.isPaused)
        assertSame(paused, engine.onTick(paused, 200_000L, 200_000L))
        assertSame(paused, engine.startNextLeg(paused))
        assertSame(paused, engine.confirmArrival(paused, 0L))
        assertSame(paused, engine.near(paused, metres = 0.0, at = 0L))

        val resumed = engine.resume(paused, nowEpochMillis = 31_000L)
        assertFalse(resumed.progress.isPaused)
        assertEquals(81_000L, resumed.progress.dwellingUntilEpochMillis)
    }

    @Test
    fun `steps that do not fit the state change nothing`() {
        val plan = plan(stops = 2)
        val engine = ExternalMapEngine(plan)
        val onTheWay = engine.start(initial(plan))
        assertSame(onTheWay, engine.startNextLeg(onTheWay))
        assertSame(onTheWay, engine.resume(onTheWay, 0L))
        assertSame(onTheWay, engine.start(onTheWay))

        val over = ExternalTripState(onTheWay.progress.copy(state = NavigationState.COMPLETED))
        assertSame(over, engine.end(over))
        assertSame(over, engine.confirmArrival(over, 0L))
        assertSame(over, engine.pause(over, 0L))
        val ended = engine.end(onTheWay)
        assertSame(ended, engine.confirmArrival(ended, 0L))
        assertSame(ended, engine.startNextLeg(ended))
        assertSame(ended, engine.pause(ended, 0L))
    }

    @Test
    fun `a trip ended on the way goes on to the same stop later`() {
        val plan = plan(stops = 3, dwellMinutes = 1)
        val engine = ExternalMapEngine(plan)
        val second = engine.startNextLeg(engine.confirmArrival(engine.start(initial(plan)), nowEpochMillis = 0L))

        for (state in listOf(second, engine.pause(second, nowEpochMillis = 5_000L))) {
            val ended = engine.end(state)
            assertEquals(NavigationState.PLANNED, ended.progress.state)
            assertEquals(setOf("point-0"), ended.progress.completedPointIds)
            assertEquals(1, ended.progress.legIndex)
            assertFalse(ended.progress.isPaused)
            assertNull(ended.progress.pausedAtEpochMillis)

            val again = engine.start(ended)
            assertEquals(NavigationState.NAVIGATING, again.progress.state)
            assertEquals(1, again.progress.legIndex)
        }
    }

    @Test
    fun `a trip ended at a stop goes on to the next one later`() {
        val plan = plan(stops = 2, dwellMinutes = 1)
        val engine = ExternalMapEngine(plan)
        val staying = engine.confirmArrival(engine.start(initial(plan)), nowEpochMillis = 0L)

        for (state in listOf(staying, engine.onTick(staying, 60_000L, 0L), engine.pause(staying, 10_000L))) {
            val ended = engine.end(state)
            assertEquals(NavigationState.PLANNED, ended.progress.state)
            assertEquals(1, ended.progress.legIndex)
            assertNull(ended.progress.dwellingUntilEpochMillis)
            assertEquals(setOf("point-0"), engine.start(ended).progress.completedPointIds)
        }
    }

    @Test
    fun `a trip ended at the last stop is finished unless the way back is left`() {
        val oneWay = plan(stops = 1, dwellMinutes = 1)
        val atTheEnd = ExternalMapEngine(oneWay).let { it.end(it.confirmArrival(it.start(initial(oneWay)), 0L)) }
        assertEquals(NavigationState.COMPLETED, atTheEnd.progress.state)

        val roundTrip = plan(stops = 1, dwellMinutes = 1, endPolicy = EndPolicy.RETURN_TO_START)
        val beforeTheWayBack = ExternalMapEngine(roundTrip).let { it.end(it.confirmArrival(it.start(initial(roundTrip)), 0L)) }
        assertEquals(NavigationState.PLANNED, beforeTheWayBack.progress.state)
        assertEquals(1, beforeTheWayBack.progress.legIndex)
    }

    @Test
    fun `without a stay an arrival says at once whether the trip is over`() {
        val plan = plan(stops = 2, dwellMinutes = 0)
        val engine = ExternalMapEngine(plan)

        val first = engine.confirmArrival(engine.start(initial(plan)), nowEpochMillis = 0L)
        assertEquals(NavigationState.NEXT_STOP, first.progress.state)
        assertNull(first.progress.dwellingUntilEpochMillis)

        val last = engine.confirmArrival(engine.startNextLeg(first), nowEpochMillis = 0L)
        assertEquals(NavigationState.COMPLETED, last.progress.state)
        assertEquals(setOf("point-0", "point-1"), last.progress.completedPointIds)
    }

    @Test
    fun `a trip guided in the app is refused`() {
        assertThrows(IllegalArgumentException::class.java) { ExternalMapEngine(plan(stops = 1).copy(externalMap = null)) }
    }

    private fun ExternalMapEngine.near(state: ExternalTripState, metres: Double, at: Long, accuracy: Double = 10.0) =
        onLocation(
            state,
            ExternalTripFix(GeoPoint(35.0 + metres / METRES_PER_DEGREE, 139.0), accuracy, elapsedRealtimeMillis = at),
        )

    private fun initial(plan: TourPlan) = ExternalTripState(NavigationProgress(plan.id))

    /** The first stop is at 35, 139, where [near] measures from. */
    private fun plan(stops: Int, dwellMinutes: Int = 0, endPolicy: EndPolicy = EndPolicy.OPEN): TourPlan {
        val points = (0 until stops).map { PilgrimagePoint("point-$it", "Point $it", GeoPoint(35.0 + it * 0.1, 139.0)) }
        return TourPlan(
            id = "tour",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = points,
            orderedPoints = points,
            legs = emptyList(),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = endPolicy,
            estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
            dwellMinutes = dwellMinutes,
            initialStart = GeoPoint(34.9, 139.0),
        ).forExternalMap(ExternalMapApp.GOOGLE_MAPS)
    }

    private companion object {
        /** Of latitude, on the sphere the app measures distances with. */
        const val METRES_PER_DEGREE = 6_371_000.0 * Math.PI / 180.0
    }
}
