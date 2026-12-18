package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent
import java.time.LocalTime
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
    fun aRideShowsTheLocalTimeAtTheStopAndItsPlatform() {
        assertEquals(listOf("10:41", "站台 3"), transitStopDetails("2026-12-17T01:41:00Z", "Asia/Tokyo", "3"))
        assertEquals(listOf("10:41"), transitStopDetails("2026-12-17T10:41:00+09:00", null, null))
        assertEquals(listOf("站台 3"), transitStopDetails(null, "Asia/Tokyo", "3"))
        assertEquals(emptyList<String>(), transitStopDetails(null, null, null))
    }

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
    fun kindFollowsModeForEveryProvider() {
        MapProvider.entries.forEach { provider ->
            val road = plan(provider = provider)
            assertEquals(NavigationKind.ROAD, navigationKind(road, running(road, NavigationState.NAVIGATING)))
            assertFalse(hasTransitJourney(road))
            val transit = plan(mode = TravelMode.TRANSIT, provider = provider)
            assertEquals(NavigationKind.TRANSIT, navigationKind(transit, running(transit, NavigationState.NAVIGATING)))
            assertTrue(hasTransitJourney(transit))
        }
    }

    @Test
    fun aTripInAMapAppHasItsOwnCardAndOnlyAStraightDistance() {
        val plan = plan(mode = TravelMode.TRANSIT).copy(endPolicy = EndPolicy.RETURN_TO_START).forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        val state = running(plan, NavigationState.NAVIGATING)

        assertEquals(NavigationKind.EXTERNAL, navigationKind(plan, state))
        assertFalse(hasTransitJourney(plan))
        assertEquals("第 1 段 · 共 ${plan.legs.size} 段 · 等待定位", navigationStatusLine(plan, state))
        assertEquals(
            "第 1 段 · 共 ${plan.legs.size} 段 · 直线 850 米",
            navigationStatusLine(plan, state.copy(currentTargetDistanceMeters = 850.0)),
        )
        assertEquals("路线由 Google 地图规划", navigationSource(plan))
        assertEquals(
            NavigationCopy.BACK_TO_START,
            navigationHeadline(plan, running(plan, NavigationState.NAVIGATING, legIndex = plan.legs.lastIndex)),
        )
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
    fun theLargeFiguresAreTheLegUnderWayWithoutTheLegsAfterIt() {
        val first = leg(start, a, a.id).copy(distanceMeters = 20_000.0, durationSeconds = 4_000.0)
        val second = leg(a, b, b.id).copy(distanceMeters = 3_000.0, durationSeconds = 600.0)
        val plan = plan(legs = listOf(first, second))
        val straight = TourOptimizer.haversineMeters(start.coordinate, a.coordinate)
        val onTheWay = running(plan, NavigationState.NAVIGATING)

        val halfWay = navigationGlance(plan, onTheWay.copy(remainingDistanceMeters = straight / 2 + second.distanceMeters))
        assertEquals(straight / 2, requireNotNull(halfWay).distanceMeters, 0.5)
        assertEquals("half the straight way is half the planned time", 2_000.0, requireNotNull(halfWay.secondsLeft), 1.0)

        // Without a position the route counts the whole leg, which is longer than the straight way.
        val unlocated = navigationGlance(plan, onTheWay.copy(remainingDistanceMeters = first.distanceMeters + second.distanceMeters))
        assertEquals(20_000.0, requireNotNull(unlocated).distanceMeters, 0.5)
        assertEquals("never more than the planned time", 4_000.0, requireNotNull(unlocated.secondsLeft), 1.0)

        val lastLeg = navigationGlance(plan, running(plan, NavigationState.NAVIGATING, legIndex = 1).copy(remainingDistanceMeters = 900.0))
        assertEquals(900.0, requireNotNull(lastLeg).distanceMeters, 0.5)
    }

    @Test
    fun aRideHasNoGuessedArrivalAndAStopHasNoFigures() {
        val ride = leg(start, a, a.id).copy(
            distanceMeters = 5_000.0,
            durationSeconds = 900.0,
            transit = TransitLegDetails(vehicleMode = "SUBWAY"),
        )
        val plan = plan(legs = listOf(ride), mode = TravelMode.TRANSIT)
        val riding = running(plan, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 5_000.0)

        assertNull("the timetable says when a ride arrives", requireNotNull(navigationGlance(plan, riding)).secondsLeft)
        assertNull("no distance is known yet", navigationGlance(plan, riding.copy(remainingDistanceMeters = 0.0)))
        listOf(NavigationState.PLANNED, NavigationState.DWELLING, NavigationState.COMPLETED, NavigationState.ENDED).forEach { state ->
            assertNull("$state", navigationGlance(plan, running(plan, state).copy(remainingDistanceMeters = 5_000.0)))
        }
        val external = plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertNull(navigationGlance(external, running(external, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 5_000.0)))
    }

    @Test
    fun theArrivalIsAClockTimeToTheNearestMinute() {
        assertEquals("10:00", arrivalClock(600.0, LocalTime.of(9, 50, 20)))
        assertEquals("10:01", arrivalClock(600.0, LocalTime.of(9, 50, 40)))
        assertEquals("past midnight", "00:00", arrivalClock(40.0, LocalTime.of(23, 59, 30)))
    }

    @Test
    fun statusLineSaysStateLegAndWhatTheWholeRouteHasLeft() {
        val plan = plan()
        val navigating = running(plan, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 850.0)
        assertEquals("第 1 段 · 共 2 段 · 全程还有 850 米", navigationStatusLine(plan, navigating))
        // On the last leg the large figure already says how far it is.
        val lastLeg = running(plan, NavigationState.NAVIGATING, legIndex = 1).copy(remainingDistanceMeters = 850.0)
        assertEquals("第 2 段 · 共 2 段", navigationStatusLine(plan, lastLeg))
        // Before setting off there is no figure, so the line still says it.
        val notStarted = running(plan, NavigationState.PLANNED, legIndex = 1).copy(remainingDistanceMeters = 850.0)
        assertNull(navigationGlance(plan, notStarted))
        assertTrue(requireNotNull(navigationStatusLine(plan, notStarted)).endsWith("第 2 段 · 共 2 段 · 全程还有 850 米"))
        // Unknown distance is left out rather than shown as zero.
        assertEquals("第 1 段 · 共 2 段", navigationStatusLine(plan, navigating.copy(remainingDistanceMeters = 0.0)))
        // Dwelling before the first leg still reads as leg 1.
        assertEquals("停留中 · 第 1 段 · 共 2 段", navigationStatusLine(plan, running(plan, NavigationState.DWELLING, legIndex = -1)))
        assertNull(navigationStatusLine(plan, running(plan, NavigationState.COMPLETED)))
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
    fun sourceNamesTheRouteService() {
        assertEquals(NavigationCopy.SOURCE_GOOGLE, navigationSource(plan()))
        assertEquals(NavigationCopy.SOURCE_AMAP, navigationSource(plan(provider = MapProvider.AMAP)))
        assertEquals(
            NavigationCopy.SOURCE_TRANSITOUS,
            navigationSource(plan(mode = TravelMode.TRANSIT, provider = MapProvider.TRANSITOUS)),
        )
    }

    @Test
    fun theWalkLeftOfATransitTripNamesWhoPlannedTheWalk() {
        val walk = leg(a, b, b.id).copy(provider = MapProvider.GOOGLE)
        val rest = plan(mode = TravelMode.TRANSIT, provider = MapProvider.TRANSITOUS).copy(legs = listOf(walk))
        assertEquals(NavigationCopy.SOURCE_GOOGLE, navigationSource(rest))
        // With a ride in it the trip is Transitous's, short walks included.
        val ride = walk.copy(mode = TravelMode.TRANSIT, provider = MapProvider.TRANSITOUS)
        assertEquals(NavigationCopy.SOURCE_TRANSITOUS, navigationSource(rest.copy(legs = listOf(walk, ride))))
    }

    @Test
    fun aTransitTripWithoutAPositionGoesOnByTheTimetableWhereItHasOne() {
        val timed = TransitLegDetails(
            vehicleMode = "SUBWAY",
            departureTime = "2026-12-17T10:27:00+09:00",
            arrivalTime = "2026-12-17T10:41:00+09:00",
        )
        val trip = plan(
            legs = listOf(
                leg(start, a, null),
                leg(start, a, null).copy(transit = timed),
                leg(start, a, null),
                leg(start, a, null).copy(transit = TransitLegDetails(vehicleMode = "SUBWAY")),
                leg(a, b, b.id),
            ),
            mode = TravelMode.TRANSIT,
        )
        fun notice(legIndex: Int) =
            staleLocationNotice(trip, running(trip, NavigationState.NAVIGATING, legIndex).copy(isLocationStale = true))

        assertEquals("the walk to a ride with a departure time", NavigationCopy.TIMETABLE_WITHOUT_LOCATION, notice(0))
        assertEquals("a ride with an arrival time", NavigationCopy.TIMETABLE_WITHOUT_LOCATION, notice(1))
        assertEquals("the walk to a ride without a timetable", NavigationCopy.WAITING_FOR_LOCATION, notice(2))
        assertEquals("a ride without a timetable", NavigationCopy.WAITING_FOR_LOCATION, notice(3))
        assertEquals("the walk to a chosen place", NavigationCopy.WAITING_FOR_LOCATION, notice(4))
    }

    @Test
    fun aRoadTripWithoutAPositionWaitsForOne() {
        val road = plan()
        val stale = running(road, NavigationState.NAVIGATING).copy(isLocationStale = true)

        assertEquals(NavigationCopy.WAITING_FOR_LOCATION, staleLocationNotice(road, stale))
        assertNull("a current position needs no notice", staleLocationNotice(road, stale.copy(isLocationStale = false)))
    }

    @Test
    fun aStalePositionIsOnlyMentionedWhileTheUserIsOnTheWay() {
        val road = plan()
        fun notice(state: NavigationState) = staleLocationNotice(road, running(road, state).copy(isLocationStale = true))

        listOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP).forEach { state ->
            assertEquals("$state", NavigationCopy.WAITING_FOR_LOCATION, notice(state))
        }
        listOf(NavigationState.PLANNED, NavigationState.DWELLING, NavigationState.COMPLETED, NavigationState.ENDED).forEach { state ->
            assertNull("$state", notice(state))
        }
        // A tour that is not running waits for nothing.
        val stopped = running(road, NavigationState.NAVIGATING).copy(isLocationStale = true, isRunning = false)
        assertNull(staleLocationNotice(road, stopped))
    }

    @Test
    fun theMapAppCardKeepsItsOwnWordsForAMissingPosition() {
        val external = plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        val stale = running(external, NavigationState.NAVIGATING).copy(isLocationStale = true)

        assertEquals(NavigationKind.EXTERNAL, navigationKind(external, stale))
        assertNull(staleLocationNotice(external, stale))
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
        provider: MapProvider = MapProvider.GOOGLE,
    ) = TourPlan(
        id = "tour",
        anime = Anime(1L, "Anime"),
        selectedPoints = listOf(start, a, b),
        orderedPoints = listOf(start, a, b),
        legs = legs.map { it.copy(mode = mode) },
        mode = mode,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 1.0,
        attribution = emptyList(),
        mapProvider = provider,
    )
}
