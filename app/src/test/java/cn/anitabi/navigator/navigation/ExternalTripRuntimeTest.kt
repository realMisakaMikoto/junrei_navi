package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.ExternalTripState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.navigation.navigationStatusLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalTripRuntimeTest {
    private val trip = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b")).forExternalMap(ExternalMapApp.GOOGLE_MAPS)
    private val here = GeoPoint(35.0, 139.0)

    @Test
    fun `a trip that is about to begin is on screen before its service has read it`() {
        val nothing = NavigationRuntimeState()
        val another = running(NavigationProgress("another")).copy(plan = trip.copy(id = "another"), errorMessage = "old", currentLocation = here)

        listOf(nothing, another).forEach { before ->
            val shown = externalTripBeforeItsService(before, trip)

            assertEquals(trip, shown.plan)
            assertEquals(NavigationProgress(trip.id), shown.progress)
            assertFalse("nothing leads the way yet", shown.isInHand)
            assertNull(shown.errorMessage)
            assertEquals("where the user is just now does not depend on the trip", before.currentLocation, shown.currentLocation)
        }
    }

    @Test
    fun `the places reached are ticked from the first moment on`() {
        val stored = NavigationProgress(trip.id, completedPointIds = setOf("a"), legIndex = 1)

        assertEquals(stored, externalTripBeforeItsService(NavigationRuntimeState(), trip, stored).progress)
        val shownBefore = NavigationRuntimeState(plan = trip, progress = stored, errorMessage = "the location is off")
        val again = externalTripBeforeItsService(shownBefore, trip)
        assertEquals("what is on screen already is known", stored, again.progress)
        assertNull("the next try may well succeed", again.errorMessage)
    }

    @Test
    fun `a second tap leaves a trip alone that its service has`() {
        val guided = running(NavigationProgress(trip.id, state = NavigationState.NAVIGATING))

        assertSame(guided, externalTripBeforeItsService(guided, trip))
    }

    @Test
    fun `what a trip asks for goes with the message about it`() {
        val waiting = externalTripBeforeItsService(NavigationRuntimeState(), trip).withMessage("allow one of them", TripNeed.CONTROL)
        val state = ExternalTripState(NavigationProgress(trip.id, isPaused = true))

        val stillSaid = externalTripRuntime(waiting, trip, state, isRunning = false, errorMessage = waiting.errorMessage)
        assertEquals("said again when the trip is saved", TripNeed.CONTROL, stillSaid.needs)
        assertNull(externalTripRuntime(waiting, trip, state, isRunning = false, errorMessage = "not saved").needs)
        assertNull(externalTripRuntime(waiting, trip, state, isRunning = true).needs)
        assertNull("another message asks for nothing", waiting.withMessage("not saved").needs)
    }

    @Test
    fun `an old position tells no distance`() {
        val onTheWay = ExternalTripState(NavigationProgress(trip.id, state = NavigationState.NAVIGATING), targetDistanceMeters = 1_234.0)
        val before = NavigationRuntimeState(currentLocation = here)

        val current = externalTripRuntime(before, trip, onTheWay, isRunning = true)
        assertEquals(1_234.0, current.currentTargetDistanceMeters!!, 0.0)
        assertEquals("${NavigationCopy.leg(1, 2)} · ${CommonCopy.straightDistance(1_234.0)}", navigationStatusLine(trip, current))

        val old = externalTripRuntime(before.copy(isLocationStale = true), trip, onTheWay, isRunning = true)
        assertNull(old.currentTargetDistanceMeters)
        assertEquals("${NavigationCopy.leg(1, 2)} · ${ExternalMapCopy.WAITING_LOCATION}", navigationStatusLine(trip, old))
        assertEquals("the map still draws where it was", here, old.currentLocation)
    }

    @Test
    fun `the card says the same as the window to one who came near and walked on`() {
        val near = ExternalTripState(NavigationProgress(trip.id, state = NavigationState.ARRIVING), targetDistanceMeters = 380.0)
        val shown = externalTripRuntime(running(near.progress), trip, near, isRunning = true)

        assertEquals(ExternalMapCopy.wasNear(externalTripTarget(trip, near.progress)), shown.instruction)
        assertEquals("第 1 段 · 共 2 段 · 直线 380 米", navigationStatusLine(trip, shown))
        val back = externalTripRuntime(shown, trip, near.copy(targetDistanceMeters = 60.0), isRunning = true)
        assertEquals(ExternalMapCopy.arriving(externalTripTarget(trip, near.progress)), back.instruction)
        assertEquals("快到了 · 第 1 段 · 共 2 段 · 直线 60 米", navigationStatusLine(trip, back))
    }

    @Test
    fun `almost there does not come back when the position of one who walked on is lost`() {
        val near = ExternalTripState(NavigationProgress(trip.id, state = NavigationState.ARRIVING), targetDistanceMeters = 5_000.0)
        val underground = running(near.progress).copy(isLocationStale = true)

        val shown = externalTripRuntime(underground, trip, near, isRunning = true)
        assertEquals(ExternalMapCopy.wasNear(externalTripTarget(trip, near.progress)), shown.instruction)
        assertEquals("第 1 段 · 共 2 段 · ${ExternalMapCopy.WAITING_LOCATION}", navigationStatusLine(trip, shown))
        val readAgain = externalTripRuntime(NavigationRuntimeState(), trip, ExternalTripState(near.progress), isRunning = true)
        assertEquals("after Android ended the app", shown.instruction, readAgain.instruction)
    }

    @Test
    fun `nobody looks for the position while a trip is paused`() {
        val before = NavigationRuntimeState().withFix(here, accuracyMeters = 5.0)
        val onTheWay = NavigationProgress(trip.id, state = NavigationState.NAVIGATING)

        assertFalse(externalTripRuntime(before, trip, ExternalTripState(onTheWay), isRunning = true).isLocationApproximate)
        val paused = externalTripRuntime(before, trip, ExternalTripState(onTheWay.copy(isPaused = true)), isRunning = false)
        assertEquals("the map still draws where it was", here, paused.currentLocation)
        assertTrue("but not as if the user were there now", paused.isLocationApproximate)
    }

    private fun running(progress: NavigationProgress) = NavigationRuntimeState(plan = trip, progress = progress, isRunning = true)
}
