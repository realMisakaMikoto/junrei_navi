package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.SavedTour
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationServiceActionPolicyTest {
    @Test
    fun `foreground promotion failure preserves recovery data and stops running flags`() {
        val plan = plan()
        val progress = NavigationProgress(
            tourId = plan.id,
            state = NavigationState.NAVIGATING,
        )
        val previous = NavigationRuntimeState(
            plan = plan,
            progress = progress,
            instruction = "old",
            isRunning = true,
            isRerouting = true,
            isPreparing = true,
        )

        val failed = navigationRuntimeAfterForegroundPromotionFailure(previous, "blocked", needsLocationPermission = true)

        assertFalse(failed.isRunning)
        assertFalse(failed.isRerouting)
        assertFalse(failed.isPreparing)
        assertTrue(failed.needsLocationPermission)
        assertEquals("blocked", failed.errorMessage)
        assertEquals("the message says it once", "", failed.instruction)
        assertSame(plan, failed.plan)
        assertSame(progress, failed.progress)
    }

    @Test
    fun `a trip without the location permission is shown as it was with the reason beside it`() {
        val plan = plan()
        val saved = NavigationProgress(tourId = plan.id, state = NavigationState.DWELLING, completedPointIds = setOf("point"))

        val afterRestart = navigationRuntimeAfterRefusedStart(
            NavigationRuntimeState(), plan, "allow it", saved, needsLocationPermission = true,
        )
        assertSame(plan, afterRestart.plan)
        assertSame(saved, afterRestart.progress)
        assertEquals("allow it", afterRestart.errorMessage)
        assertTrue(afterRestart.needsLocationPermission)
        assertFalse(afterRestart.isInHand)

        val again = navigationRuntimeAfterRefusedStart(afterRestart, plan, "open the app")
        assertSame("a caller that does not know how far the trip is does not lose it", saved, again.progress)
        assertFalse(again.needsLocationPermission)
        val other = navigationRuntimeAfterRefusedStart(afterRestart, plan.copy(id = "other"), "open the app")
        assertNull("another trip has reached none of these places", other.progress)
    }

    @Test
    fun `a trip that is being started is in hand and shows nothing of what went wrong before`() {
        val plan = plan()
        val saved = NavigationProgress(tourId = plan.id, state = NavigationState.NAVIGATING, completedPointIds = setOf("point"))
        val here = GeoPoint(35.1, 139.1)
        val failed = NavigationRuntimeState(
            plan = plan, progress = saved, currentLocation = here, errorMessage = "no position", needsLocationPermission = true,
            offersExternalMap = true,
        )

        val preparing = navigationRuntimeWhilePreparing(failed, plan)

        assertTrue(preparing.isPreparing)
        assertTrue(preparing.isInHand)
        assertFalse("guidance has not begun", preparing.isRunning)
        assertNull(preparing.errorMessage)
        assertFalse(preparing.needsLocationPermission)
        assertFalse(preparing.offersExternalMap)
        assertSame(saved, preparing.progress)
        assertEquals("the map keeps the user", here, preparing.currentLocation)
    }

    @Test
    fun `foreground promotion catches security and restricted-start runtime failures`() {
        listOf<RuntimeException>(SecurityException("permission"), IllegalStateException("background"))
            .forEach { expected ->
                var failures = 0
                val promoted = tryLocationForegroundPromotion(
                    promote = { throw expected },
                    onFailure = { actual ->
                        assertSame(expected, actual)
                        failures += 1
                    },
                )

                assertFalse(promoted)
                assertEquals(1, failures)
        }
    }

    @Test
    fun `only the current persisted terminal navigation can be finalized`() {
        val plan = plan()
        val terminal = NavigationProgress(tourId = plan.id, state = NavigationState.COMPLETED)
        fun canFinalize(
            persistedProgress: NavigationProgress = terminal,
            expectedGeneration: Long = 7L,
            currentGeneration: Long = 7L,
            stopping: Boolean = false,
            currentPlan: TourPlan? = plan,
            currentProgress: NavigationProgress? = persistedProgress,
        ): Boolean = shouldFinalizePersistedTerminalNavigation(
                persistedPlan = plan,
                persistedProgress = persistedProgress,
                expectedGeneration = expectedGeneration,
                currentGeneration = currentGeneration,
                stopping = stopping,
                currentPlan = currentPlan,
                currentProgress = currentProgress,
            )

        assertTrue(canFinalize())
        assertTrue(canFinalize(persistedProgress = terminal.copy(state = NavigationState.ENDED)))
        assertFalse(canFinalize(expectedGeneration = 6L))
        assertFalse(canFinalize(stopping = true))
        assertFalse(canFinalize(currentPlan = plan.copy(attribution = listOf("newer"))))
        assertFalse(canFinalize(currentProgress = terminal.copy(state = NavigationState.NAVIGATING)))
        assertFalse(
            canFinalize(
                persistedProgress = terminal.copy(state = NavigationState.NAVIGATING),
            ),
        )
    }

    @Test
    fun `failed reload never stops a different loading or stored tour`() {
        val requested = plan()
        val other = requested.copy(id = "other-tour")
        val progress = NavigationProgress(tourId = requested.id, state = NavigationState.NAVIGATING)

        assertFalse(
            shouldStopAfterReloadFailure(
                requestedPlan = requested,
                requestedProgress = progress,
                expectedRuntimePlan = requested,
                expectedRuntimeProgress = progress,
                latestPersisted = savedTour(requested, progress),
                runtime = NavigationRuntimeState(
                    plan = other,
                    progress = progress.copy(tourId = other.id),
                    isRunning = false,
                ),
                activeTourId = requested.id,
            ),
        )
        assertFalse(
            shouldStopAfterReloadFailure(
                requestedPlan = requested,
                requestedProgress = progress,
                expectedRuntimePlan = requested,
                expectedRuntimeProgress = progress,
                latestPersisted = savedTour(requested, progress),
                runtime = NavigationRuntimeState(plan = requested, progress = progress, isRunning = false),
                activeTourId = other.id,
            ),
        )
    }

    @Test
    fun `failed reload can stop only the unchanged requested tour`() {
        val requested = plan()
        val progress = NavigationProgress(tourId = requested.id, state = NavigationState.NAVIGATING)

        assertTrue(
            shouldStopAfterReloadFailure(
                requestedPlan = requested,
                requestedProgress = progress,
                expectedRuntimePlan = requested,
                expectedRuntimeProgress = progress,
                latestPersisted = savedTour(requested, progress),
                runtime = NavigationRuntimeState(plan = requested, progress = progress, isRunning = false),
                activeTourId = requested.id,
            ),
        )
        val newer = requested.copy(attribution = listOf("newer"))
        assertFalse(
            shouldStopAfterReloadFailure(
                requestedPlan = requested,
                requestedProgress = progress,
                expectedRuntimePlan = requested,
                expectedRuntimeProgress = progress,
                latestPersisted = savedTour(newer, progress),
                runtime = NavigationRuntimeState(plan = requested, progress = progress, isRunning = false),
                activeTourId = requested.id,
            ),
        )
    }

    @Test
    fun `reload progress changes do not make a persisted edit look lost`() {
        val requested = plan().copy(attribution = listOf("edited"))
        val original = plan()
        val completed = NavigationProgress(tourId = requested.id, state = NavigationState.COMPLETED)

        assertTrue(activeEditPlanStillPersisted(requested, savedTour(requested, completed)))
        assertFalse(activeEditPlanStillPersisted(requested, savedTour(original, completed)))
        assertFalse(activeEditPlanStillPersisted(requested, null))
    }

    private fun savedTour(plan: TourPlan, progress: NavigationProgress) = SavedTour(
        storedTour = StoredTourV2.from(plan, progress),
        plan = plan,
        progress = progress,
        routeNeedsRefresh = false,
    )

    private fun plan(): TourPlan {
        val point = PilgrimagePoint("point", "Point", GeoPoint(35.0, 139.0))
        return TourPlan(
            id = "tour",
            anime = Anime(1L, "Test"),
            selectedPoints = listOf(point),
            orderedPoints = listOf(point),
            legs = emptyList(),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
            initialStart = point.coordinate,
            mapProvider = MapProvider.TRANSITOUS,
        )
    }
}
