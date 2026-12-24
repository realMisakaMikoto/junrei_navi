package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.ActiveTourEditUiState
import cn.anitabi.navigator.ui.copy.FutureStopsCopy
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.a
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.b
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.leg
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.running
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.start
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The places after the one the user heads for, as the card offers to change them. */
class LaterStopsTest {
    private val trip = NavigationFixtures.plan()
    private val another = PilgrimagePoint("c", "Stop C", GeoPoint(1.3, 1.3))

    @Test
    fun `later stops can be changed while the trip is under way`() {
        assertTrue(canEdit(trip, NavigationState.NAVIGATING))
        assertTrue("at a place too", canEdit(trip, NavigationState.DWELLING))
        listOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED).forEach { state ->
            assertFalse("$state", canEdit(trip, state, offered = listOf(another)))
        }
    }

    @Test
    fun `at the last place there is something to change only when a place can be added`() {
        assertFalse("on the way there", canEdit(trip, NavigationState.NAVIGATING, legIndex = 1))
        assertFalse("and once there", canEdit(trip, NavigationState.DWELLING, legIndex = 1))
        assertFalse("the places of the trip are no new ones", canEdit(trip, NavigationState.DWELLING, 1, offered = listOf(a, b)))
        assertTrue(canEdit(trip, NavigationState.DWELLING, legIndex = 1, offered = listOf(a, b, another)))
    }

    @Test
    fun `an end that was chosen stays the end`() {
        val toItsEnd = trip.copy(endPolicy = EndPolicy.FIXED)
        assertFalse("it can neither be moved nor taken out", canEdit(toItsEnd, NavigationState.NAVIGATING))
        assertTrue("a place before it can be added", canEdit(toItsEnd, NavigationState.NAVIGATING, offered = listOf(another)))
        assertFalse("nothing comes after it", canEdit(toItsEnd, NavigationState.NAVIGATING, legIndex = 1, offered = listOf(another)))
    }

    @Test
    fun `without a way to a place there is nothing to change yet`() {
        val back = NavigationFixtures.plan(legs = listOf(leg(start, a, a.id), leg(a, start, null)))
        assertFalse("on the way back", canEdit(back, NavigationState.NAVIGATING, legIndex = 1, offered = listOf(another)))
        val waiting = trip.copy(legs = emptyList())
        assertFalse("before the route", canEdit(waiting, NavigationState.DWELLING, legIndex = -1, offered = listOf(another)))
    }

    @Test
    fun `every later stop can be moved but a chosen end`() {
        val stops = listOf(a, b, another)
        assertEquals(0..2, ActiveTourEditUiState(futurePoints = stops).movableStops())
        assertEquals("the others change places in front of it", 0..1, ActiveTourEditUiState(futurePoints = stops, fixedEndPointId = "c").movableStops())
        assertTrue("it stays where it is", ActiveTourEditUiState(futurePoints = listOf(another), fixedEndPointId = "c").movableStops().isEmpty())
        assertTrue(ActiveTourEditUiState().movableStops().isEmpty())
    }

    @Test
    fun `a place to add says how far it lies from the way`() {
        assertEquals("离路线 320 米", offRoute(318.0))
        assertEquals("离路线 1.2 公里", offRoute(1_234.0))
        assertEquals("passed anyway", FutureStopsCopy.BESIDE_ROUTE, offRoute(12.0))
        assertNull("there is no way yet", offRoute(null))
    }

    private fun canEdit(plan: TourPlan, state: NavigationState, legIndex: Int = 0, offered: List<PilgrimagePoint> = emptyList()) =
        canEditLaterStops(running(plan, state, legIndex), offered)
}
