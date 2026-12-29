package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.StoredRoutingError
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.keyFailureMessage
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationFailureMessageTest {
    @Test
    fun `a used up quota, a key or an own server is told as while planning`() {
        listOf(
            ApiException.QuotaExhausted(),
            ApiException.QuotaExhausted(MapProvider.GOOGLE),
            ApiException.KeyMissing(KeyService.GOOGLE),
            ApiException.KeyRejected(KeyService.GOOGLE, KeyProblem.INVALID),
            ApiException.OwnServer(OwnServerProblem.UNREACHABLE, MapProvider.GOOGLE),
        ).forEach { failure ->
            assertEquals(requireNotNull(keyFailureMessage(failure)), navigationFailureMessage(failure))
        }
    }

    @Test
    fun `a network error tells a phone without network from a service out of reach`() {
        val failure = ApiException.Network(IOException("private network detail"))

        assertEquals(RouteErrorCopy.NETWORK, navigationFailureMessage(failure))
        assertEquals(RouteErrorCopy.OFFLINE, navigationFailureMessage(failure, isOffline = true))
    }

    @Test
    fun `a look for a route went unanswered only when nobody was reached`() {
        assertTrue(isUnanswered(ApiException.Network(IOException("TEST_ONLY"))))
        assertTrue(isUnanswered(ApiException.OwnServer(OwnServerProblem.UNREACHABLE)))
        val answers = listOf(ApiException.OwnServer(OwnServerProblem.UPSTREAM), ApiException.NoRoute(), ApiException.QuotaExhausted(), IllegalStateException())
        answers.forEach { assertFalse("$it", isUnanswered(it)) }
    }

    @Test
    fun `upstream failure is not described as missing transit coverage`() {
        assertEquals(RouteErrorCopy.UPSTREAM, navigationFailureMessage(ApiException.UpstreamUnavailable()))
        assertEquals(PlannerCopy.NO_ROUTE, navigationFailureMessage(ApiException.NoRoute()))
    }

    @Test
    fun `trouble with the position says what helps`() {
        assertEquals(PermissionCopy.NAV_LOCATION, navigationFailureMessage(MissingLocationPermissionException()))
        assertEquals(MessageCopy.LOCATION_OFF, navigationFailureMessage(LocationServicesDisabledException()))
        assertEquals(NavigationMessageCopy.NO_POSITION, navigationFailureMessage(LocationUnavailableException("no provider answered")))
    }

    @Test
    fun `what a program error says itself is never shown`() {
        listOf(
            IllegalStateException("There is no trip to stop"),
            IOException("disk I/O error"),
            NullPointerException(),
        ).forEach { failure ->
            assertEquals(NavigationMessageCopy.NOT_STARTED, navigationFailureMessage(failure))
            assertEquals(NavigationMessageCopy.NOT_STARTED, navigationFailureMessage(failure, isOffline = true))
        }
        assertEquals(RouteErrorCopy.CHANGED, navigationFailureMessage(ConcurrentTourUpdateException()))
    }

    @Test
    fun `a trip that is refused says why in its own words`() {
        val refused = TripRefusedException(NavigationMessageCopy.NO_TRIP, IOException("private detail"))

        assertEquals(NavigationMessageCopy.NO_TRIP, navigationFailureMessage(refused))
    }

    @Test
    fun `a step that a full storage does not keep says so, and one called off is no failure`() {
        val refused = assertThrows(TripRefusedException::class.java) { storingStep { throw IOException("disk I/O error") } }

        assertEquals(NavigationMessageCopy.STEP_NOT_SAVED, navigationFailureMessage(refused))
        assertThrows(CancellationException::class.java) { storingStep { throw CancellationException() } }
        assertEquals("kept", storingStep { "kept" })
    }

    @Test
    fun `every reason a saved trip has no map is told in the words of the planner`() {
        assertEquals(
            listOf(
                RouteErrorCopy.REGION_UNKNOWN,
                RouteErrorCopy.MIXED_MAPS,
                RouteErrorCopy.MIXED_TRANSIT,
                RouteErrorCopy.REGION_DATA,
            ),
            StoredRoutingError.entries.map(::storedRoutingErrorMessage),
        )
    }

    @Test
    fun `failure recovery never copies progress from another tour`() {
        val oldProgress = NavigationProgress(
            tourId = "old-tour",
            legIndex = 3,
            completedPointIds = setOf("old-stop"),
            state = NavigationState.NAVIGATING,
        )
        val shown = NavigationRuntimeState(plan = emptyPlan("old-tour"), progress = oldProgress)

        assertNull(shown.progressOf(emptyPlan("new-tour")))
        assertEquals(oldProgress, shown.progressOf(emptyPlan("old-tour")))
    }

    @Test
    fun `failure state replaces the plan and clears stale progress from another tour`() {
        val oldPlan = emptyPlan("old-tour")
        val currentPlan = emptyPlan("new-tour")
        val oldProgress = NavigationProgress(
            tourId = oldPlan.id,
            legIndex = 3,
            state = NavigationState.NAVIGATING,
        )

        val result = navigationRuntimeAfterFailure(
            previous = NavigationRuntimeState(plan = oldPlan, progress = oldProgress, instruction = "turn", isRunning = true),
            currentPlan = currentPlan,
            progress = null,
            message = "failed",
        )

        assertEquals(currentPlan, result.plan)
        assertNull(result.progress)
        assertEquals("failed", result.errorMessage)
        assertEquals("the message says it once", "", result.instruction)
        assertEquals(false, result.isRunning)
    }

    @Test
    fun `only what the user can allow or switch on leads to the settings`() {
        assertEquals(TripNeed.LOCATION, tripNeedOf(MissingLocationPermissionException()))
        assertEquals(TripNeed.LOCATION_SWITCH, tripNeedOf(LocationServicesDisabledException()))
        assertEquals(TripNeed.CONTROL, tripNeedOf(TripRefusedException(ExternalMapCopy.NEED_CONTROL, need = TripNeed.CONTROL)))
        assertNull("no satellite in sight", tripNeedOf(LocationUnavailableException("no provider answered")))
        assertNull(tripNeedOf(TripRefusedException(NavigationMessageCopy.NO_TRIP)))
        assertNull(tripNeedOf(IOException("disk I/O error")))
    }

    @Test
    fun `what the trip needs is said until it is there or something else goes wrong`() {
        val preparing = NavigationRuntimeState(plan = emptyPlan("tour"), isPreparing = true)

        val refused = navigationRuntimeAfterFailure(preparing, null, null, "switch it on", TripNeed.LOCATION_SWITCH)
        assertEquals(TripNeed.LOCATION_SWITCH, refused.needs)
        assertFalse("nothing is looked for any more", refused.isInHand)
        assertNull(navigationRuntimeAfterFailure(refused, null, null, "no route").needs)

        assertEquals("allowed, but still switched off", refused, refused.withNeedMet(TripNeed.LOCATION))
        val met = refused.withNeedMet(TripNeed.LOCATION_SWITCH)
        assertNull(met.errorMessage)
        assertNull(met.needs)
        assertEquals("the trip still waits for the user", refused.plan, met.plan)
        val noRoute = navigationRuntimeAfterFailure(refused, null, null, "no route")
        assertEquals("another message is left alone", noRoute, noRoute.withNeedMet(TripNeed.LOCATION_SWITCH))
    }

    @Test
    fun `a position that nobody renews any more is shown as an old one`() {
        val here = GeoPoint(35.0, 139.0)
        val plan = emptyPlan("tour")
        val led = NavigationRuntimeState(plan = plan, isRunning = true).withFix(here, accuracyMeters = 5.0)
        assertFalse(led.isLocationApproximate)

        listOf(
            navigationRuntimeAfterFailure(led, null, null, "the location is off"),
            navigationRuntimeAfterForegroundPromotionFailure(led, "not now"),
            navigationRuntimeAfterRefusedStart(led, plan, "allow it"),
        ).forEach { waiting ->
            assertEquals("the map still draws where it was", here, waiting.currentLocation)
            assertTrue("but not as if the user were there now", waiting.isLocationApproximate)
            assertFalse("until a new one comes", waiting.withFix(here, accuracyMeters = 5.0).isLocationApproximate)
        }
    }

    @Test
    fun `superseded cleanup still persists rollback without stopping the new service`() = runBlocking {
        var persisted = false
        var stopped = false

        completeNavigationCleanup(
            expectedGeneration = 1L,
            currentGeneration = { 2L },
            beforeLeaving = { persisted = true },
            stopService = { stopped = true },
        )

        assertEquals(true, persisted)
        assertEquals(false, stopped)
    }

    private fun emptyPlan(id: String) = TourPlan(
        id = id,
        anime = Anime(subjectId = 1, name = "Test"),
        selectedPoints = emptyList(),
        orderedPoints = emptyList(),
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
    )
}
