package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.TripNeed
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.plan
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.running
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoverFooterTest {
    private val closedOnTheWay = running(plan(legs = emptyList()), NavigationState.NAVIGATING).copy(isRunning = false)
    private val stopped = running(plan(), NavigationState.PLANNED).copy(isRunning = false)

    @Test
    fun aTripThatFailedIsTriedAgain() {
        val failed = waitingTrip(closedOnTheWay.copy(errorMessage = "no position"))
        assertTrue(failed.isRetry)
        assertFalse(failed.isBusy)
        assertFalse("a trip that failed can still be ended", waitingTrip(stopped.copy(errorMessage = "no position")).isStopped)
    }

    @Test
    fun withoutThePermissionNothingWasTriedYet() {
        val waiting = waitingTrip(closedOnTheWay.copy(errorMessage = "allow it", needs = TripNeed.LOCATION))
        assertFalse(waiting.isRetry)
        assertFalse("the button asks for the permission", waiting.isBusy)
        val switchedOff = waitingTrip(closedOnTheWay.copy(errorMessage = "switch it on", needs = TripNeed.LOCATION_SWITCH))
        assertTrue("the app has looked for the position", switchedOff.isRetry)
    }

    @Test
    fun theWaysToControlATripStandWhereItGoesOnInAMapApp() {
        val inTheApp = running(plan(), NavigationState.NAVIGATING).copy(isRunning = false)
        val planInMapApp = plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        val inMapApp = running(planInMapApp, NavigationState.NAVIGATING)
        assertTrue(saysHowToControl(planInMapApp, inMapApp))
        assertFalse(saysHowToControl(plan(), inTheApp))
        assertTrue("it was to go on in one, and nothing could stop it there", saysHowToControl(plan(), inTheApp.copy(needs = TripNeed.CONTROL)))
        assertFalse(saysHowToControl(plan(), inTheApp.copy(needs = TripNeed.EXACT_LOCATION)))
        assertFalse("a trip that is over needs nothing", saysHowToControl(planInMapApp, running(planInMapApp, NavigationState.COMPLETED)))
    }

    @Test
    fun whileTheAppLooksForTheWayASecondStartWaits() {
        val busy = waitingTrip(stopped.copy(isPreparing = true))
        assertTrue(busy.isBusy)
        assertFalse(busy.isRetry)
        assertFalse("it can be ended meanwhile", busy.isStopped)
    }

    @Test
    fun aTripThatWasEndedHasNothingLeftToEnd() {
        assertTrue(waitingTrip(stopped).isStopped)
        assertFalse("nobody ended it", waitingTrip(closedOnTheWay).isStopped)
        assertFalse(waitingTrip(NavigationRuntimeState(plan = plan())).isStopped)
        assertEquals(waitingTrip(stopped), waitingTrip(stopped.copy(plan = plan(legs = emptyList()))))
    }
}
