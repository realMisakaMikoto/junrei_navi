package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.navigation.NavigationRuntimeState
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
        val waiting = waitingTrip(closedOnTheWay.copy(errorMessage = "allow it", needsLocationPermission = true))
        assertFalse(waiting.isRetry)
        assertFalse("the button asks for the permission", waiting.isBusy)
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
