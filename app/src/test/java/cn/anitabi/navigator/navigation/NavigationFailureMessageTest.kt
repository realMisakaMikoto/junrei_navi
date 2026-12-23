package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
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
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.keyFailureMessage
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationFailureMessageTest {
    @Test
    fun `a used up quota, a key or an own server is told as while planning`() {
        listOf(
            ApiException.QuotaExhausted(),
            ApiException.QuotaExhausted(MapProvider.GOOGLE),
            ApiException.KeyMissing(KeyService.AMAP),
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
        val refused = TripRefusedException(NavigationMessageCopy.TRIP_OVER, IOException("private detail"))

        assertEquals(NavigationMessageCopy.TRIP_OVER, navigationFailureMessage(refused))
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
    fun `failed navigation becomes resumable instead of remaining in progress`() {
        val progress = NavigationProgress(
            tourId = "tour",
            legIndex = 3,
            state = NavigationState.NAVIGATING,
            offRouteSinceEpochMillis = 123L,
        )

        val resumable = requireNotNull(resumableProgressAfterFailure(progress))

        assertEquals(NavigationState.PLANNED, resumable.state)
        assertEquals(3, resumable.legIndex)
        assertNull(resumable.offRouteSinceEpochMillis)
    }

    @Test
    fun `completed navigation is never reopened after a later failure`() {
        val progress = NavigationProgress(tourId = "tour", state = NavigationState.COMPLETED)

        assertNull(resumableProgressAfterFailure(progress))
    }

    @Test
    fun `failure recovery never copies progress from another tour`() {
        val oldProgress = NavigationProgress(
            tourId = "old-tour",
            legIndex = 3,
            completedPointIds = setOf("old-stop"),
            state = NavigationState.NAVIGATING,
        )

        assertNull(
            resumableProgressForTourAfterFailure(
                tourId = "new-tour",
                engineProgress = oldProgress,
                runtimeProgress = oldProgress,
            ),
        )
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
    fun `only a missing permission lets the card ask for it`() {
        val preparing = NavigationRuntimeState(plan = emptyPlan("tour"), isPreparing = true)

        val refused = navigationRuntimeAfterFailure(preparing, null, null, "allow it", needsLocationPermission = true)
        assertTrue(refused.needsLocationPermission)
        assertFalse("nothing is looked for any more", refused.isInHand)
        assertFalse(navigationRuntimeAfterFailure(refused, null, null, "no route").needsLocationPermission)
    }

    @Test
    fun `superseded cleanup still persists rollback without stopping the new service`() = runBlocking {
        var persisted = false
        var stopped = false

        completeNavigationCleanup(
            expectedGeneration = 1L,
            currentGeneration = { 2L },
            persistRollback = { persisted = true },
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
