package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.ui.planner.RecordedRoutes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the place a trip begins at counts as reached, and where it leads somebody who set out somewhere else. */
class StartPlaceTest {
    private val start = place("start", 35.0)
    private val a = place("a", 35.02)
    private val b = place("b", 35.04)
    private val home = GeoPoint(34.97, 139.0)

    @Test
    fun `whoever is at the start has set out there, as far as the position can tell`() {
        fun isAtStart(meters: Double, accuracy: Double) =
            canHaveSetOutAt(start.coordinate, northOfStart(meters), accuracy, TravelMode.WALK)

        assertTrue(isAtStart(meters = 140.0, accuracy = 5.0))
        assertFalse(isAtStart(meters = 170.0, accuracy = 5.0))
        assertTrue("it can be as far off as it says", isAtStart(meters = 170.0, accuracy = 40.0))
        assertFalse(isAtStart(meters = 3_000.0, accuracy = 40.0))
    }

    @Test
    fun `a first position that comes late allows for the way made until then`() {
        fun canHaveLeft(meters: Double, mode: TravelMode) =
            canHaveSetOutAt(start.coordinate, northOfStart(meters), 10.0, mode, blindMillis = 300_000L)

        assertTrue("five minutes on foot out of a station", canHaveLeft(500.0, TravelMode.WALK))
        assertFalse(canHaveLeft(3_000.0, TravelMode.WALK))
        assertTrue("or underground by train", canHaveLeft(3_000.0, TravelMode.TRANSIT))
    }

    @Test
    fun `somebody far from the start still has to go there, and the way is asked for once`() {
        val engine = begin()
        assertEquals("until a position tells", setOf("start"), engine.progress.completedPointIds)

        val first = engine.onLocation(home, 1_000L, accuracyMeters = 8.0)

        assertTrue(first.requestReroute)
        assertEquals(emptySet<String>(), first.progress.completedPointIds)
        assertTrue(first.progress.isStartAStop)
        assertEquals(0, trip().reachedCount(first.progress))
        assertEquals(start, trip().startLeftOut(first.progress))
        val later = (2_000L..60_000L step 1_000L).map { engine.onLocation(home, it, accuracyMeters = 8.0) }
        assertEquals("never a second time, also not for having left the route", 0, later.count(NavigationUpdate::requestReroute))
        // From here on it is the road that was left, as at any other time.
        assertTrue(engine.onLocation(home, 61_000L, accuracyMeters = 8.0).requestReroute)
    }

    @Test
    fun `a transit trip asks for that way as well, and only once`() {
        val engine = begin(trip(mode = TravelMode.TRANSIT))

        assertTrue(engine.onLocation(home, 1_000L).requestReroute)
        assertFalse((2_000L..200_000L step 1_000L).any { engine.onLocation(home, it).requestReroute })
    }

    @Test
    fun `at the start everything stays as it was`() {
        val engine = begin()
        val before = engine.progress

        assertFalse(engine.onLocation(northOfStart(20.0), 1_000L, accuracyMeters = 8.0).requestReroute)
        val seenThere = before.copy(isStartUnseen = false)
        assertEquals(seenThere, engine.progress)
        // Now they are on their way, and a position far off says nothing of where they set out.
        engine.onLocation(northOfStart(600.0), 2_000L, accuracyMeters = 8.0)
        assertEquals(seenThere, engine.progress)
    }

    @Test
    fun `a coarse position can show the user at the start but not deny it`() {
        val far = begin()
        assertFalse(far.onLocation(home, 1_000L, accuracyMeters = 100.0).requestReroute)
        assertEquals(setOf("start"), far.progress.completedPointIds)
        assertTrue(far.onLocation(home, 2_000L, accuracyMeters = 30.0).requestReroute)

        val inTheStation = begin()
        inTheStation.onLocation(northOfStart(200.0), 1_000L, accuracyMeters = 100.0)
        assertFalse(inTheStation.onLocation(northOfStart(400.0), 60_000L, accuracyMeters = 8.0).requestReroute)
        assertEquals(setOf("start"), inTheStation.progress.completedPointIds)
    }

    @Test
    fun `out of a station the first position comes late and some way off`() {
        val engine = begin()
        (1_000L..240_000L step 1_000L).forEach(engine::onTick)

        assertFalse(engine.onLocation(northOfStart(500.0), 241_000L, accuracyMeters = 8.0).requestReroute)
        assertEquals(setOf("start"), engine.progress.completedPointIds)
    }

    @Test
    fun `that time goes on counting when another engine takes over`() {
        val trip = trip(mode = TravelMode.TRANSIT)
        val laterPlacesChanged: (NavigationEngine) -> NavigationEngine = { before ->
            NavigationEngine(trip.copy(legs = trip.legs.dropLast(1)), before.progress).also { it.takeOverFrom(before) }
        }
        val newRoute: (NavigationEngine) -> NavigationEngine = { before ->
            NavigationEngine(trip.copy(legs = listOf(leg(home, a)) + trip.legs.drop(1)), before.progress).also { it.goOnFrom(before) }
        }
        listOf(laterPlacesChanged, newRoute).forEach { change ->
            val before = begin(trip)
            (1_000L..150_000L step 1_000L).forEach(before::onTick)
            val after = change(before)
            (151_000L..170_000L step 1_000L).forEach(after::onTick)

            assertFalse("on the train since the start", after.onLocation(northOfStart(1_850.0), 171_000L, accuracyMeters = 8.0).requestReroute)
            assertEquals(setOf("start"), after.progress.completedPointIds)
        }
    }

    @Test
    fun `after a long time without any position nobody can tell any more where the user set out`() {
        val engine = begin()
        (1_000L..301_000L step 1_000L).forEach(engine::onTick)
        assertTrue("for five minutes a position can", engine.progress.isStartUnseen)

        engine.onTick(302_000L)

        assertFalse(engine.progress.isStartUnseen)
        assertFalse(engine.onLocation(home, 303_000L, accuracyMeters = 8.0).requestReroute)
        assertEquals(setOf("start"), engine.progress.completedPointIds)
    }

    @Test
    fun `indoors, where positions are coarse, the start stays open for as long as that takes`() {
        val engine = begin()
        (1_000L..900_000L step 1_000L).forEach { engine.onLocation(home, it, accuracyMeters = 100.0); engine.onTick(it) }

        assertTrue(engine.onLocation(home, 901_000L, accuracyMeters = 8.0).requestReroute)
        assertEquals(emptySet<String>(), engine.progress.completedPointIds)
    }

    @Test
    fun `new times looked up before the first position leave the start open`() {
        val trip = trip(mode = TravelMode.TRANSIT)
        val asked = begin(trip).progress
        val newRoute = trip.copy(orderedPoints = listOf(a, b), legs = listOf(leg(home, a), leg(a.coordinate, b)))

        val taken = newRoute.withUnseenStartOf(trip, asked)

        assertEquals(listOf(start, a, b), taken.orderedPoints)
        assertTrue(NavigationEngine(taken, asked).onLocation(home, 1_000L, accuracyMeters = 8.0).requestReroute)
        assertEquals("seen there, it is behind the user", newRoute, newRoute.withUnseenStartOf(trip, asked.withStartReached(start)))
        assertEquals(trip, trip.withUnseenStartOf(trip, asked))
        assertEquals(
            "it stands at the same place as another one",
            listOf(start, a), newRoute.copy(orderedPoints = listOf(a, start)).withUnseenStartOf(trip, asked).orderedPoints,
        )
    }

    @Test
    fun `the first position at the start does not make a route useless that is on its way`() {
        val trip = trip(mode = TravelMode.TRANSIT)
        val engine = begin(trip)
        val underWay = engine.progress
        val transfer = underWay.copy(state = NavigationState.NEXT_STOP)
        engine.onLocation(northOfStart(20.0), 1_000L, accuracyMeters = 8.0)
        assertNotEquals(underWay, engine.progress)

        assertTrue(trip.stillWantsRoute(trip, askedAt = underWay, current = engine.progress))
        assertTrue(trip.stillWantsRoute(trip, askedAt = transfer, current = transfer.copy(isStartUnseen = false)))
        assertEquals(trip.stageOf(underWay), trip.stageOf(engine.progress))
    }

    @Test
    fun `behind the last place a start that was left out is still to come`() {
        val trip = trip()
        fun atTheLastPlace() = NavigationEngine(trip, stayAt(b, "a", "b").copy(isStartAStop = true))

        val here = atTheLastPlace()
        assertEquals(start, trip.startComingLast(here.progress))
        assertFalse("they are still there", trip.isRouteUsedUp(here.progress))
        val leaving = here.leaveStop().progress
        val byTheClock = atTheLastPlace().onTick(STAY_ENDS).progress

        listOf(leaving, byTheClock).forEach { progress ->
            assertEquals(NavigationState.NEXT_STOP, progress.state)
            assertTrue(trip.isRouteUsedUp(progress))
        }
        assertEquals("it waits for the way there", leaving, here.onTick(STAY_ENDS).progress)
        assertEquals(NavigationState.PLANNED, trip.stoppedAt(leaving).state)
        assertTrue("and does so when it is stopped", trip.isRouteUsedUp(trip.stoppedAt(leaving)))
    }

    @Test
    fun `behind the last place a trip whose start was reached is complete`() {
        val trip = trip()
        val here = NavigationEngine(trip, stayAt(b, "start", "a", "b"))

        assertNull(trip.startComingLast(here.progress))
        assertEquals(NavigationState.COMPLETED, here.leaveStop().progress.state)
        assertFalse(trip.isRouteUsedUp(here.progress))
    }

    @Test
    fun `a round trip leads to the start in the end, however the arrival there is told`() {
        val roundTrip = trip(endPolicy = EndPolicy.RETURN_TO_START).let { it.copy(legs = it.legs + it.legs.last().backTo(start.coordinate)) }
        val lastStay = stayAt(b, "a", "b").copy(isStartAStop = true)
        assertNull("the way back leads there", roundTrip.startComingLast(lastStay))

        val back = NavigationEngine(roundTrip, lastStay.copy(legIndex = 2, state = NavigationState.NAVIGATING))
        back.manualArrival()
        val end = back.onTick(STAY_ENDS).progress

        assertEquals(NavigationState.COMPLETED, end.state)
        assertEquals(3, roundTrip.reachedCount(end))
    }

    @Test
    fun `somebody already at the next place has reached that one and is led to the start afterwards`() {
        val engine = begin()

        val arrived = engine.onLocation(a.coordinate, 1_000L)
        assertEquals(NavigationState.ARRIVING, arrived.progress.state)
        assertFalse("the way is planned when they go on", arrived.requestReroute)
        assertEquals(setOf("a"), engine.onTick(1_500L).progress.completedPointIds)

        engine.leaveStop()
        engine.onTick(2_000L)
        val goingOn = engine.onLocation(a.coordinate, 3_000L)
        assertTrue(goingOn.requestReroute)
        assertEquals(setOf("a"), goingOn.progress.completedPointIds)
    }

    @Test
    fun `once another place is reached no position tells any more where the trip began`() {
        val engine = begin()
        engine.manualArrival()
        engine.onTick(1_000L)
        engine.leaveStop()
        engine.onTick(2_000L)

        assertFalse(engine.onLocation(home, 3_000L).requestReroute)
        assertEquals(setOf("start", "a"), engine.progress.completedPointIds)
    }

    @Test
    fun `without a route to it the start is reached by coming near`() {
        val engine = begin()
        engine.onLocation(home, 1_000L)

        val near = engine.onLocation(northOfStart(-40.0), 600_000L)

        assertEquals(setOf("start"), near.progress.completedPointIds)
        assertFalse(near.progress.isStartAStop)
        assertFalse(near.requestReroute)
        assertNull(trip().startLeftOut(near.progress))
    }

    @Test
    fun `on the route that leads there the start is reached like any other place`() {
        val led = trip().ledFrom(home)
        val engine = NavigationEngine(led, NavigationProgress(TRIP, state = NavigationState.NAVIGATING, isStartAStop = true))

        assertFalse(engine.onLocation(home, 1_000L).requestReroute)
        assertEquals(NavigationState.NAVIGATING, engine.onLocation(northOfStart(-100.0), 2_000L).progress.state)
        assertEquals("a place is reached from close by", emptySet<String>(), engine.progress.completedPointIds)
        engine.onLocation(start.coordinate, 3_000L)
        val staying = engine.onTick(4_000L).progress
        assertEquals(NavigationState.DWELLING, staying.state)
        assertEquals(setOf("start"), staying.completedPointIds)
        assertEquals(1, led.reachedCount(staying))
    }

    @Test
    fun `a trip that goes on by its old route is led to the start it left out`() {
        val stopped = NavigationProgress(TRIP, isStartAStop = true)
        fun goOn() = NavigationEngine(trip(), stopped).also { it.start() }

        assertTrue(goOn().onLocation(home, 1_000L).requestReroute)
        val there = goOn().onLocation(northOfStart(30.0), 1_000L)
        assertFalse(there.requestReroute)
        assertEquals(setOf("start"), there.progress.completedPointIds)
    }

    @Test
    fun `a start that was ruled out is not reached by a time without any position`() {
        // As long as somebody needs from there to the next place, two kilometres on.
        mapOf(TravelMode.WALK to 1_200_000L, TravelMode.DRIVE to 120_000L, TravelMode.TRANSIT to 120_000L).forEach { (mode, blindMillis) ->
            val engine = begin(trip(mode = mode))
            assertEquals(NavigationState.ARRIVING, engine.onLocation(a.coordinate, 1_000L).progress.state)
            (2_000L..blindMillis step 1_000L).forEach(engine::onTick)
            engine.leaveStop()
            engine.onTick(blindMillis + 1_000L)

            val goingOn = engine.onLocation(a.coordinate, blindMillis + 2_000L)

            assertEquals("$mode", setOf("a"), goingOn.progress.completedPointIds)
            assertTrue("$mode", goingOn.requestReroute)
        }
    }

    @Test
    fun `nor is it when the trip goes on and the first position comes late`() {
        val engine = NavigationEngine(trip(mode = TravelMode.TRANSIT), NavigationProgress(TRIP, isStartAStop = true)).also { it.start() }
        (1_000L..60_000L step 1_000L).forEach(engine::onTick)

        val seen = engine.onLocation(northOfStart(1_000.0), 61_000L)

        assertEquals(emptySet<String>(), seen.progress.completedPointIds)
        assertTrue(seen.requestReroute)
    }

    @Test
    fun `the way to the start is wanted wherever on the old route the user seems to be`() {
        val trip = trip()
        val asked = begin(trip).apply { onLocation(home, 1_000L) }.progress
        assertNotNull(asked.offRouteSinceEpochMillis)

        assertTrue(trip.stillWantsRoute(trip, askedAt = asked, current = asked))
        assertTrue("back on it", trip.stillWantsRoute(trip, asked, asked.copy(offRouteSinceEpochMillis = null)))
        assertTrue("further on it", trip.stillWantsRoute(trip, asked, asked.copy(legIndex = 1)))
        assertFalse(trip.stillWantsRoute(trip, asked, asked.copy(completedPointIds = setOf("a"))))
        assertFalse("near the start by now", trip.stillWantsRoute(trip, asked, asked.withStartReached(start)))
        assertFalse("arriving", trip.stillWantsRoute(trip, asked, asked.copy(state = NavigationState.ARRIVING, legIndex = 1)))
    }

    @Test
    fun `other routes are wanted as before`() {
        val trip = trip()
        val offRoute = NavigationProgress(
            TRIP, completedPointIds = setOf("start"), state = NavigationState.NAVIGATING, offRouteSinceEpochMillis = 5L,
        )

        assertTrue(trip.stillWantsRoute(trip, offRoute, offRoute))
        assertFalse("back on the road", trip.stillWantsRoute(trip, offRoute, offRoute.copy(offRouteSinceEpochMillis = null)))
    }

    @Test
    fun `the way planned from here leads through the start first and a round trip back to it`() = runBlocking {
        val routes = RecordedRoutes()
        val planner = TourPlanner(
            roadProvider = routes,
            transitProvider = routes,
            classifyTerritory = { TerritoryRegion.OTHER },
            regionDataVersion = { "TEST_ONLY-region-v1" },
        )
        val roundTrip = trip(endPolicy = EndPolicy.RETURN_TO_START)
        val progress = begin(roundTrip).apply { onLocation(home, 1_000L) }.progress

        val led = planner.replanRemaining(roundTrip, home, progress.completedPointIds, "2026-12-22T10:00:00+08:00", keepOrder = true)

        assertEquals(listOf(home, start.coordinate, a.coordinate, b.coordinate, start.coordinate), routes.roads.single())
        assertEquals("one request, and no matrix", 1, routes.requests)
        assertEquals(listOf("start", "a", "b", null), led.legs.map { it.destinationPointId })
        assertEquals("the trip still begins there", start.coordinate, led.initialStart)
        assertEquals(start, led.startAhead(progress))
        assertNull("a leg leads there now", led.startLeftOut(progress))
    }

    private fun begin(trip: TourPlan = trip()): NavigationEngine =
        NavigationEngine(trip, NavigationProgress(TRIP, completedPointIds = setOf("start"), isStartUnseen = true)).also { it.start() }

    private fun stayAt(place: PilgrimagePoint, vararg reached: String) = NavigationProgress(
        TRIP,
        legIndex = trip().legs.indexOfFirst { it.destinationPointId == place.id },
        completedPointIds = reached.toSet(),
        state = NavigationState.DWELLING,
        dwellingUntilEpochMillis = STAY_ENDS,
    )

    private fun TourLeg.backTo(place: GeoPoint) = copy(from = to, to = place, geometry = listOf(to, place), destinationPointId = null)

    private fun northOfStart(meters: Double) = GeoPoint(35.0 + meters / METERS_PER_DEGREE, 139.0)

    private fun place(id: String, latitude: Double) = PilgrimagePoint(id, "TEST_ONLY_$id", GeoPoint(latitude, 139.0))

    private fun trip(mode: TravelMode = TravelMode.WALK, endPolicy: EndPolicy = EndPolicy.OPEN) = TourPlan(
        id = TRIP,
        anime = Anime(7, "TEST_ONLY"),
        selectedPoints = listOf(start, a, b),
        orderedPoints = listOf(start, a, b),
        legs = listOf(leg(start.coordinate, a), leg(a.coordinate, b)),
        mode = mode,
        objective = RouteObjective.SHORTEST,
        endPolicy = endPolicy,
        estimatedDurationSeconds = 120.0,
        attribution = emptyList(),
        initialStart = start.coordinate,
    )

    private fun TourPlan.ledFrom(here: GeoPoint) = copy(legs = listOf(leg(here, start)) + legs)

    private fun leg(from: GeoPoint, to: PilgrimagePoint) = TourLeg(
        from, to.coordinate, TravelMode.WALK, listOf(from, to.coordinate), emptyList(), 2_200.0, 60.0, "TEST_ONLY",
        destinationPointId = to.id,
    )

    private companion object {
        const val TRIP = "trip"
        const val STAY_ENDS = 900_000L
        const val METERS_PER_DEGREE = 111_195.0
    }
}
