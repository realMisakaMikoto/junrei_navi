package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedTripActionTest {
    private val stops = listOf("a", "b", "c").map { PilgrimagePoint(it, "S-$it", GeoPoint(1.0, it.first().code.toDouble())) }
    private val plan = TourPlan(
        id = "t", anime = Anime(7, "W7"), selectedPoints = stops, orderedPoints = stops,
        legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
        endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(),
    )

    private fun stored(state: NavigationState, completed: Set<String>) =
        StoredTourV2.from(plan, NavigationProgress("t", completedPointIds = completed, state = state))

    @Test
    fun aTripStoppedPartWayGoesOnFromWhereItWas() {
        // "结束" saves the trip as planned and keeps the places reached.
        assertTrue(canContinueTrip(stored(NavigationState.PLANNED, setOf("a"))))
        // Started from the first place and stopped before the next: nothing reached yet.
        assertFalse(canContinueTrip(stored(NavigationState.PLANNED, setOf("a")).copy(startPointId = "a")))
        // Under way when the app was closed.
        assertTrue(canContinueTrip(stored(NavigationState.DWELLING, setOf("a"))))
        assertTrue(canContinueTrip(stored(NavigationState.NAVIGATING, emptySet())))
    }

    @Test
    fun aTripNeverStartedOrOverIsPlannedAgain() {
        assertFalse(canContinueTrip(StoredTourV2.from(plan, null)))
        assertFalse(canContinueTrip(stored(NavigationState.PLANNED, emptySet())))
        assertFalse(canContinueTrip(stored(NavigationState.COMPLETED, setOf("a", "b", "c"))))
        assertFalse(canContinueTrip(stored(NavigationState.ENDED, setOf("a"))))
    }

    @Test
    fun aStoppedTripCanStillBePlannedAgain() {
        // Going on may fail where a new plan would not, so a stopped trip offers both.
        assertTrue(canReplanTrip(stored(NavigationState.PLANNED, setOf("a"))))
        assertTrue(canReplanTrip(StoredTourV2.from(plan, null)))
        assertTrue(canReplanTrip(stored(NavigationState.COMPLETED, setOf("a", "b", "c"))))
        assertFalse(canReplanTrip(stored(NavigationState.DWELLING, setOf("a"))))
        assertFalse(canReplanTrip(stored(NavigationState.NAVIGATING, emptySet())))
    }
}
