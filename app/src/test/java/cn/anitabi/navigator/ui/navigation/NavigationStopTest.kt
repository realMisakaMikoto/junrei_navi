package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.navigationRuntimeAfterFailure
import cn.anitabi.navigator.navigation.navigationRuntimeWhilePreparing
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.map.GuidanceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the screen says at a place and when the user leaves it, and what the map shows then. */
class NavigationStopTest {
    private val fixtures = NavigationFixtures
    private val plan = fixtures.plan(
        legs = with(fixtures) {
            listOf(
                leg(start, a, a.id),
                leg(a, b, b.id).copy(distanceMeters = 280.0, durationSeconds = 230.0),
            )
        },
    )
    private val atFirst = fixtures.running(plan, NavigationState.DWELLING)

    @Test
    fun `at a place the card leads on, whatever the trip travels by`() {
        assertEquals(NavigationKind.AT_STOP, navigationKind(plan, atFirst))
        val transit = plan.copy(mode = TravelMode.TRANSIT)
        assertEquals(NavigationKind.AT_STOP, navigationKind(transit, atFirst))
        val external = plan.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertEquals("a map app's trip has its own card", NavigationKind.EXTERNAL, navigationKind(external, atFirst))
    }

    @Test
    fun `a trip taken up again at a place shows that place at once, and that it gets ready`() {
        val failed = navigationRuntimeAfterFailure(atFirst, plan, atFirst.progress, "TEST_ONLY problem")
        assertEquals("the card of a trip that waits", NavigationKind.ROAD, navigationKind(plan, failed))

        val preparing = navigationRuntimeWhilePreparing(failed, plan)
        assertEquals(NavigationKind.AT_STOP, navigationKind(plan, preparing))
        val untilTheNextFix = guidance(atFirst).copy(isApproximate = true)
        assertEquals("the map does not move when the trip goes on", untilTheNextFix, guidance(preparing))
        assertEquals(NavigationMessageCopy.PREPARING, cardInstruction(plan, preparing))
        assertNull("the title says where the user is", cardInstruction(plan, atFirst.copy(instruction = "已到 Stop A")))

        val withoutRoute = plan.copy(legs = emptyList())
        assertEquals("there is nothing for a map yet", NavigationKind.RECOVER, navigationKind(withoutRoute, preparing))
    }

    @Test
    fun `the card is small on the road and open where there is something to read`() {
        assertEquals(PanelDetent.COLLAPSED, defaultDetent(NavigationKind.ROAD, isRunning = true))
        assertEquals(PanelDetent.HALF, defaultDetent(NavigationKind.ROAD, isRunning = false))
        assertEquals(PanelDetent.HALF, defaultDetent(NavigationKind.AT_STOP, isRunning = true))
        assertEquals(PanelDetent.COLLAPSED, defaultDetent(NavigationKind.TRANSIT, isRunning = true))
        assertEquals(PanelDetent.HALF, defaultDetent(NavigationKind.TRANSIT, isRunning = false))
    }

    @Test
    fun `in a low window the card opens fully to show its buttons where no banner needs the room`() {
        fun inLowWindow(kind: NavigationKind, isRunning: Boolean) = defaultDetent(kind, isRunning, isLow = true)

        assertEquals(PanelDetent.EXPANDED, inLowWindow(NavigationKind.AT_STOP, isRunning = true))
        listOf(true, false).forEach { assertEquals(PanelDetent.EXPANDED, inLowWindow(NavigationKind.EXTERNAL, isRunning = it)) }
        assertEquals("a trip that waits", PanelDetent.EXPANDED, inLowWindow(NavigationKind.ROAD, isRunning = false))
        assertEquals("a trip that waits", PanelDetent.EXPANDED, inLowWindow(NavigationKind.TRANSIT, isRunning = false))
        assertEquals("the turn is on top", PanelDetent.COLLAPSED, inLowWindow(NavigationKind.ROAD, isRunning = true))
        assertEquals("the ride is on top", PanelDetent.HALF, inLowWindow(NavigationKind.TRANSIT, isRunning = true))
    }

    @Test
    fun `the next place comes with the way there`() {
        assertEquals("Stop A", stayingAt(plan, atFirst))
        assertEquals(NextStop("Stop B", TravelMode.WALK, 280.0, 230.0), nextStop(plan, atFirst))
        assertNull("the last place", nextStop(plan, fixtures.running(plan, NavigationState.DWELLING, legIndex = 1)))
    }

    @Test
    fun `at the last place a start that was left out comes next, and its way is looked up`() {
        val fromStart = plan.copy(initialStart = fixtures.start.coordinate)
        fun reachedBoth(state: NavigationState) = fixtures.running(fromStart, state, legIndex = 1).let {
            it.copy(progress = it.progress?.copy(completedPointIds = setOf("a", "b"), isStartAStop = true))
        }
        val last = reachedBoth(NavigationState.DWELLING)

        assertEquals("Stop B", stayingAt(fromStart, last))
        assertEquals(NextStop("Start", TravelMode.WALK, meters = null, seconds = null), nextStop(fromStart, last))
        assertEquals("start", headedForId(fromStart, last))
        val leaving = reachedBoth(NavigationState.NEXT_STOP)
        assertEquals("Start", navigationHeadline(fromStart, leaving))
        assertEquals(GuidanceCopy.headTo("Start"), navigationBanner(fromStart, leaving)?.text)
        assertEquals("one that was stopped there", "Start", navigationHeadline(fromStart, reachedBoth(NavigationState.PLANNED)))

        val wasThere = last.copy(progress = last.progress?.copy(completedPointIds = setOf("start", "a", "b"), isStartAStop = false))
        assertNull(nextStop(fromStart, wasThere))
        assertEquals("b", headedForId(fromStart, wasThere))
    }

    @Test
    fun `a stay at the start leads to the first place`() {
        val atStart = fixtures.running(plan, NavigationState.DWELLING, legIndex = -1)
        val arrived = atStart.copy(progress = atStart.progress?.copy(completedPointIds = setOf("start")))

        assertEquals("Start", stayingAt(plan, arrived))
        assertNull(stayingAt(plan, atStart))
        assertEquals("Stop A", nextStop(plan, arrived)?.name)
    }

    @Test
    fun `a ride to the next place has no figures, because it is planned again on leaving`() {
        val bus = TransitLegDetails(vehicleMode = "BUS")
        val transit = with(fixtures) { transitPlan(walk(to = a), walk(280.0, 230.0), ride(bus), walk(to = b)) }
        val next = requireNotNull(nextStop(transit, atFirst))

        assertEquals(TravelMode.TRANSIT, next.mode)
        assertNull(next.meters)
        assertNull(next.seconds)
        assertEquals(NextRide(bus, secondsBefore = 230.0), next.ride)
    }

    @Test
    fun `a part of a transit trip without a ride in it is a walk like any other`() {
        val transit = with(fixtures) { transitPlan(walk(to = a), walk(280.0, 230.0), walk(120.0, 100.0, to = b)) }
        assertEquals(NextStop("Stop B", TravelMode.WALK, 400.0, 330.0), nextStop(transit, atFirst))
    }

    @Test
    fun `the way back to the start has no name`() {
        val round = plan.copy(legs = plan.legs.take(1) + plan.legs[1].copy(destinationPointId = null))
        assertNull(requireNotNull(nextStop(round, atFirst)).name)
    }

    @Test
    fun `who leaves a place is shown the next one at once`() {
        val leaving = fixtures.running(plan, NavigationState.NEXT_STOP).copy(remainingDistanceMeters = 290.0)

        assertEquals(1, activeLegIndex(plan, leaving))
        assertEquals("Stop B", navigationTargetName(plan, leaving))
        assertEquals(290.0, requireNotNull(navigationGlance(plan, leaving)).distanceMeters, 0.1)
        val external = plan.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertEquals("the map app's trip keeps its own order", 0, activeLegIndex(external, leaving))
    }

    @Test
    fun `the work stays out of every line but the list of stops`() {
        val named = plan.copy(selectedPoints = plan.selectedPoints.map { it.copy(name = "《作品》· ${it.name}") })
        assertEquals("Stop A", navigationHeadline(named, fixtures.running(named, NavigationState.NAVIGATING)))
        assertEquals("Stop B", nextStop(named, atFirst)?.name)
        assertNull(placeName(named, "elsewhere"))
    }

    @Test
    fun `the button for arriving shows near the place, and all the way with a rough position`() {
        fun shows(
            meters: Double,
            isStale: Boolean = false,
            state: NavigationState = NavigationState.NAVIGATING,
            isOnlyRough: Boolean = false,
        ): Boolean = hasArrivalAtHand(
            plan,
            fixtures.running(plan, state).copy(
                remainingDistanceMeters = meters + 280.0, isLocationStale = isStale, isExactLocationMissing = isOnlyRough,
            ),
        )

        assertTrue(shows(149.0))
        assertFalse(shows(151.0))
        assertFalse("an old position tells nothing", shows(50.0, isStale = true))
        assertFalse("already there", shows(50.0, state = NavigationState.ARRIVING))
        assertTrue("nobody but the user can tell", shows(900.0, isStale = true, isOnlyRough = true))
        assertFalse("already there", shows(900.0, state = NavigationState.DWELLING, isOnlyRough = true))
    }

    @Test
    fun `minutes are never rounded away`() {
        assertEquals(1, minutesLeft(10.0))
        assertEquals(4, minutesLeft(230.0))
        assertEquals(4, minutesLeft(240.0))
        assertEquals("去下一站", NavigationCopy.GO_ON)
    }

    @Test
    fun `the map follows on the way and shows the next leg at a place`() {
        assertEquals(GuidanceView.FOLLOW, initialView(NavigationKind.ROAD, isRunning = true))
        assertEquals(GuidanceView.OVERVIEW, initialView(NavigationKind.AT_STOP, isRunning = true))
        assertEquals(GuidanceView.OVERVIEW, initialView(NavigationKind.ROAD, isRunning = false))

        val atPlace = guidance(atFirst)
        assertEquals("the leg to the next place is the one ahead", 1, atPlace.legIndex)
        assertEquals(1..1, atPlace.overviewLegs)
        assertNull("it has not begun", atPlace.position)

        val onTheWay = guidance(fixtures.running(plan, NavigationState.NAVIGATING))
        assertEquals(0, onTheWay.legIndex)
        assertEquals(0..1, onTheWay.overviewLegs)
        assertTrue(onTheWay.isOnFoot)
        assertTrue(onTheWay.framing.isHeadingUp)
    }

    @Test
    fun `after the trip every leg is behind and the map shows them all`() {
        val over = guidance(fixtures.running(plan, NavigationState.COMPLETED, legIndex = 1).copy(isRunning = false))
        assertEquals(2, over.legIndex)
        assertTrue(over.overviewLegs.isEmpty())
        val atLast = guidance(fixtures.running(plan, NavigationState.DWELLING, legIndex = 1))
        assertEquals(2, atLast.legIndex)
        assertTrue(atLast.overviewLegs.isEmpty())
    }

    @Test
    fun `the map shows a trip that was stopped at a place from there on`() {
        val stay = requireNotNull(atFirst.progress).copy(completedPointIds = setOf("start", "a"))
        val stopped = guidance(NavigationRuntimeState(plan = plan, progress = plan.stoppedAt(stay)))
        assertEquals("the leg that was walked is behind", 1, stopped.legIndex)
    }

    @Test
    fun `a map app's trip keeps north up and shows all stops`() {
        val external = plan.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        val guidance = guidance(fixtures.running(external, NavigationState.NAVIGATING), external)
        assertFalse(guidance.framing.isHeadingUp)
        assertTrue(guidance.overviewLegs.isEmpty())
    }

    private fun guidance(state: NavigationRuntimeState, of: TourPlan = plan) = mapGuidance(
        of, state.copy(currentLocation = GeoPoint(1.0, 1.0)), navigationKind(of, state), GuidanceView.FOLLOW, isHeadingUp = true,
    )
}
