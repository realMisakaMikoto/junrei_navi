package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationFormattingTest {
    private val start = PilgrimagePoint("start", "Start", GeoPoint(1.0, 1.0))
    private val a = PilgrimagePoint("a", "Stop A", GeoPoint(1.1, 1.1))
    private val b = PilgrimagePoint("b", "Stop B", GeoPoint(1.2, 1.2))

    @Test
    fun aSavedTourWithoutItsRouteOpensTheRecoveryCardWithoutAMap() {
        val plan = plan(legs = emptyList())
        val state = running(plan, NavigationState.NAVIGATING).copy(isRunning = false)
        assertEquals(NavigationKind.RECOVER, navigationKind(plan, state))
        assertEquals(PanelDetent.EXPANDED, NavigationKind.RECOVER.defaultDetent)
        assertEquals(NavigationCopy.RECOVER_TITLE, navigationHeadline(plan, state))
        assertNull(navigationStatusLine(plan, state))
        // A running tour that is still fetching its route is not a recovery.
        assertEquals(NavigationKind.ROAD, navigationKind(plan, state.copy(isRunning = true)))
    }

    @Test
    fun kindFollowsStrategyThenMode() {
        val road = plan()
        assertEquals(NavigationKind.ROAD, navigationKind(road, running(road, NavigationState.NAVIGATING)))
        val transit = plan(mode = TravelMode.TRANSIT)
        assertEquals(NavigationKind.TRANSIT, navigationKind(transit, running(transit, NavigationState.NAVIGATING)))
        assertTrue(hasTransitJourney(transit))
        val external = plan(mode = TravelMode.TRANSIT, strategy = TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN)
        assertEquals(NavigationKind.EXTERNAL, navigationKind(external, running(external, NavigationState.NAVIGATING)))
        assertFalse(hasTransitJourney(external))
    }

    @Test
    fun headlineIsTheNextStopUnlessTheTourIsOver() {
        val plan = plan()
        assertEquals("Stop A", navigationHeadline(plan, running(plan, NavigationState.NAVIGATING)))
        assertEquals("Stop B", navigationHeadline(plan, running(plan, NavigationState.NAVIGATING, legIndex = 1)))
        assertEquals(NavigationCopy.FINISHED, navigationHeadline(plan, running(plan, NavigationState.COMPLETED)))
        assertEquals(NavigationCopy.ENDED, navigationHeadline(plan, running(plan, NavigationState.ENDED)))
        val returnLeg = plan(legs = listOf(leg(start, a, a.id), leg(a, start, null)))
        assertEquals(NavigationCopy.BACK_TO_START, navigationHeadline(returnLeg, running(returnLeg, NavigationState.NAVIGATING, legIndex = 1)))
    }

    @Test
    fun statusLineSaysStateLegAndDistance() {
        val plan = plan()
        val navigating = running(plan, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 850.0)
        assertEquals("第 1 段 · 共 2 段 · 还有 850 米", navigationStatusLine(plan, navigating))
        // Unknown distance is left out rather than shown as zero.
        assertEquals("第 1 段 · 共 2 段", navigationStatusLine(plan, navigating.copy(remainingDistanceMeters = 0.0)))
        // Dwelling before the first leg still reads as leg 1.
        assertEquals("停留中 · 第 1 段 · 共 2 段", navigationStatusLine(plan, running(plan, NavigationState.DWELLING, legIndex = -1)))
        assertNull(navigationStatusLine(plan, running(plan, NavigationState.COMPLETED)))
        val external = plan(strategy = TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND)
        assertEquals(
            "第 1 段 · 共 2 段 · ${NavigationCopy.WAITING_LOCATION}",
            navigationStatusLine(external, running(external, NavigationState.NAVIGATING)),
        )
    }

    @Test
    fun futureStopsAreEditableOnlyWhileStopsRemain() {
        val plan = plan()
        assertTrue(canEditFutureStops(plan, running(plan, NavigationState.NAVIGATING)))
        assertFalse(canEditFutureStops(plan, running(plan, NavigationState.PLANNED)))
        assertFalse(canEditFutureStops(plan, running(plan, NavigationState.ENDED)))
        val returnLeg = plan(legs = listOf(leg(start, a, a.id), leg(a, start, null)))
        assertFalse(canEditFutureStops(returnLeg, running(returnLeg, NavigationState.NAVIGATING, legIndex = 1)))
    }

    @Test
    fun sourceAndOpenLabelNameTheService() {
        assertEquals(NavigationCopy.SOURCE_NAVIGATION, navigationSource(plan()))
        assertEquals(NavigationCopy.SOURCE, navigationSource(plan(mode = TravelMode.TRANSIT)))
        val japan = plan(mode = TravelMode.TRANSIT, strategy = TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN)
        assertEquals(NavigationCopy.SOURCE_JAPAN, navigationSource(japan))
        assertEquals(NavigationCopy.OPEN_GOOGLE_MAPS, openLegLabel(japan))
        val amap = plan(strategy = TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND)
        assertEquals(NavigationCopy.SOURCE_AMAP, navigationSource(amap))
        assertEquals(NavigationCopy.OPEN_AMAP, openLegLabel(amap))
    }

    private fun running(plan: TourPlan, state: NavigationState, legIndex: Int = 0) = NavigationRuntimeState(
        plan = plan,
        progress = NavigationProgress(tourId = plan.id, legIndex = legIndex, state = state),
        instruction = "",
        isRunning = true,
    )

    private fun leg(from: PilgrimagePoint, to: PilgrimagePoint, destination: String?) = TourLeg(
        from = from.coordinate,
        to = to.coordinate,
        mode = TravelMode.WALK,
        geometry = listOf(from.coordinate, to.coordinate),
        steps = emptyList(),
        distanceMeters = 1.0,
        durationSeconds = 1.0,
        source = "test",
        destinationPointId = destination,
    )

    private fun plan(
        legs: List<TourLeg> = listOf(leg(start, a, a.id), leg(a, b, b.id)),
        mode: TravelMode = TravelMode.WALK,
        strategy: TransitExecutionStrategy = TransitExecutionStrategy.IN_APP_GOOGLE_ROUTES,
    ) = TourPlan(
        id = "tour",
        anime = Anime(1L, "Anime"),
        selectedPoints = listOf(start, a, b),
        orderedPoints = listOf(start, a, b),
        legs = legs,
        mode = mode,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 1.0,
        attribution = emptyList(),
        executionStrategy = strategy,
    )
}
