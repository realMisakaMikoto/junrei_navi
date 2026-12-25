package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.map.firstStopNumber
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.a
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.b
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.leg
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.plan
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.running
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.start
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.transitPlan
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.walk
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationFormattingTest {
    @Test
    fun aRideShowsTheLocalTimeAtTheStopAndItsPlatform() {
        assertEquals(listOf("10:41", "站台 3"), transitStopDetails("10:41", "3"))
        assertEquals(listOf("当地时间 明天 10:41"), transitStopDetails("明天 10:41", null, isNamed = true))
        assertEquals(listOf("站台 3"), transitStopDetails(null, "3", isNamed = true))
        assertEquals(emptyList<String>(), transitStopDetails(null, null))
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
        assertEquals(
            NavigationCopy.BACK_TO_START,
            navigationHeadline(plan, running(plan, NavigationState.NAVIGATING, legIndex = plan.legs.lastIndex)),
        )
    }

    @Test
    fun aTripInAMapAppThatWaitsLooksForNoPosition() {
        val plan = plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        val onTheWay = running(plan, NavigationState.NAVIGATING)
        val paused = onTheWay.copy(isRunning = false, progress = onTheWay.progress?.copy(isPaused = true))
        val leg = "第 1 段 · 共 ${plan.legs.size} 段"

        assertEquals(leg, navigationStatusLine(plan, paused))
        assertEquals("What was measured before is old", leg, navigationStatusLine(plan, paused.copy(currentTargetDistanceMeters = 850.0)))
        val atThePlace = running(plan, NavigationState.DWELLING)
        assertEquals("Nothing waits for a position at a place", "停留中 · $leg", navigationStatusLine(plan, atThePlace))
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
        val onTheWay = running(plan, NavigationState.NAVIGATING)

        val position = RoutePosition(start.coordinate, 10_000.0, lengthMeters = 20_000.0, offsetMeters = 0.0, segmentIndex = 0, bearingDegrees = 0f)
        val halfWay = navigationGlance(plan, onTheWay.copy(remainingDistanceMeters = 13_000.0, routePosition = position))
        assertEquals(10_000.0, requireNotNull(halfWay).distanceMeters, 0.5)
        assertEquals("half the way is half the planned time", 2_000.0, requireNotNull(halfWay.secondsLeft), 1.0)

        // Without a position the whole leg is still to go.
        val unlocated = navigationGlance(plan, onTheWay.copy(remainingDistanceMeters = first.distanceMeters + second.distanceMeters))
        assertEquals(20_000.0, requireNotNull(unlocated).distanceMeters, 0.5)
        assertEquals("never more than the planned time", 4_000.0, requireNotNull(unlocated.secondsLeft), 1.0)

        val lastLeg = navigationGlance(plan, running(plan, NavigationState.NAVIGATING, legIndex = 1).copy(remainingDistanceMeters = 900.0))
        assertEquals(900.0, requireNotNull(lastLeg).distanceMeters, 0.5)
    }

    @Test
    fun whoeverIsFurtherAwayThanTheLegIsLongNeedsLongerThanPlanned() {
        val plan = plan(legs = listOf(leg(start, a, a.id).copy(distanceMeters = 130.0, durationSeconds = 120.0)))
        val farFromItsStart = RoutePosition(start.coordinate, 0.0, lengthMeters = 130.0, offsetMeters = 2_600.0, segmentIndex = 0, bearingDegrees = 0f)

        val glance = navigationGlance(
            plan,
            running(plan, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 2_600.0, routePosition = farFromItsStart),
        )

        assertEquals(2_600.0, requireNotNull(glance).distanceMeters, 0.5)
        assertEquals("at the pace of the route", 2_400.0, requireNotNull(glance.secondsLeft), 1.0)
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
        fun at(time: String) = ZonedDateTime.parse("2026-12-17T$time+09:00")
        assertEquals("10:00", arrivalClock(600.0, at("09:50:20")))
        assertEquals("10:01", arrivalClock(600.0, at("09:50:40")))
        assertEquals("past midnight", "明天 00:00", arrivalClock(40.0, at("23:59:30")))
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
        assertEquals("待出发 · 第 2 段 · 共 2 段 · 全程还有 850 米", navigationStatusLine(plan, notStarted))
        // Unknown distance is left out rather than shown as zero.
        assertEquals("第 1 段 · 共 2 段", navigationStatusLine(plan, navigating.copy(remainingDistanceMeters = 0.0)))
        // Dwelling before the first leg still reads as leg 1.
        assertEquals("停留中 · 第 1 段 · 共 2 段", navigationStatusLine(plan, running(plan, NavigationState.DWELLING, legIndex = -1)))
        assertNull(navigationStatusLine(plan, running(plan, NavigationState.COMPLETED)))
    }

    @Test
    fun whereARideHasNoLengthTheWalksDoNotPassForTheWholeWay() {
        val unknown = transitPlan(walk(300.0), NavigationFixtures.ride(null, 0.0), walk(200.0, to = a), walk(400.0, to = b))
        fun line(legIndex: Int, meters: Double) =
            navigationStatusLine(unknown, running(unknown, NavigationState.NAVIGATING, legIndex).copy(remainingDistanceMeters = meters))
        assertNull(line(legIndex = 0, meters = 900.0))
        assertNull(line(legIndex = 1, meters = 600.0))
        assertEquals("the ride is behind", "全程还有 600 米", line(legIndex = 2, meters = 600.0))

        val twoAtOneSpot = plan(listOf(walk(500.0, to = a), walk(0.0, to = b), walk(300.0, to = start)), TravelMode.DRIVE)
        val driving = running(twoAtOneSpot, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 800.0)
        assertTrue("on a road no length is none", requireNotNull(navigationStatusLine(twoAtOneSpot, driving)).endsWith("全程还有 800 米"))
    }

    @Test
    fun aTripStoppedAtAPlaceIsHeadedByTheNextOne() {
        val plan = plan()
        val stay = NavigationProgress(plan.id, completedPointIds = setOf("start", "a"), state = NavigationState.DWELLING, dwellingUntilEpochMillis = 1L)
        val stopped = NavigationRuntimeState(plan = plan, progress = plan.stoppedAt(stay))
        assertEquals(NavigationState.PLANNED, stopped.progress?.state)
        assertEquals("the leg to the place it was stopped at is saved", 0, stopped.progress?.legIndex)

        assertEquals(1, activeLegIndex(plan, stopped))
        assertEquals("Stop B", navigationHeadline(plan, stopped))
        assertEquals("b", headedForId(plan, stopped))
        assertEquals("it has set out already", "第 2 段 · 共 2 段", navigationStatusLine(plan, stopped))

        val onTheWay = plan.stoppedAt(stay.copy(completedPointIds = setOf("start"), state = NavigationState.NAVIGATING))
        assertEquals("stopped on the way to a", "Stop A", navigationHeadline(plan, stopped.copy(progress = onTheWay)))
        val new = stopped.copy(progress = NavigationProgress(plan.id))
        assertEquals("待出发 · 第 1 段 · 共 2 段", navigationStatusLine(plan, new))
        val waiting = plan.copy(legs = emptyList())
        assertEquals("without a route the first place that is left", "b", headedForId(waiting, stopped.copy(plan = waiting)))
    }

    @Test
    fun aWalkToAStationIsHeadedByThePlaceBehindTheRide() {
        // The walk and the ride end at no chosen place; the walk after them does.
        val legs = listOf(leg(start, a, null), leg(start, a, null), leg(start, a, a.id), leg(a, b, b.id))
        val plan = plan(legs = legs, mode = TravelMode.TRANSIT)
        val walking = running(plan, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 850.0)
        assertEquals("Stop A", navigationHeadline(plan, walking))
        // Walks and rides are no places, so nobody is told how many there are.
        assertEquals("全程还有 850 米", navigationStatusLine(plan, walking))
        assertNull(navigationStatusLine(plan, walking.copy(remainingDistanceMeters = 0.0)))

        // On the way to the last place the large figure says what is left.
        val lastWalk = running(plan, NavigationState.NAVIGATING, legIndex = 3).copy(remainingDistanceMeters = 850.0)
        assertEquals("Stop B", navigationHeadline(plan, lastWalk))
        assertNull(navigationStatusLine(plan, lastWalk))
    }

    @Test
    fun aRoundTripByTransitIsHeadedByItsStartFromTheFirstWalkOnTheWayBack() {
        val plan = plan(legs = listOf(leg(start, a, a.id), leg(a, start, null), leg(a, start, null)), mode = TravelMode.TRANSIT)
        assertEquals("Stop A", navigationHeadline(plan, running(plan, NavigationState.NAVIGATING)))
        assertEquals(NavigationCopy.BACK_TO_START, navigationHeadline(plan, running(plan, NavigationState.NAVIGATING, legIndex = 1)))
    }

    @Test
    fun aTripThatWaitsForItsRouteIsHeadedByTheFirstPlaceNotReachedYet() {
        val plan = plan(legs = emptyList())
        val waiting = running(plan, NavigationState.NAVIGATING)
        val afterTwo = waiting.copy(progress = waiting.progress?.copy(completedPointIds = setOf("start", "a")))
        assertEquals("Stop B", navigationHeadline(plan, afterTwo))
        assertEquals("b", headedForId(plan, afterTwo))
    }

    @Test
    fun theListOfTheCardNumbersThePlacesAsTheMapDoes() {
        // The start and the first place were reached, then the way was planned again from there.
        val reached = linkedSetOf(start.id, a.id)
        val plannedAgain = plan(legs = listOf(leg(a, b, b.id))).copy(orderedPoints = listOf(b))
        val listed = plannedAgain.placesInOrder(reached)
        assertEquals(listOf(start, a, b), listed)
        assertEquals(firstStopNumber(plannedAgain, reached), listed.indexOf(b) + 1)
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
        fun notice(legIndex: Int, hasOldTimes: Boolean = false, isLost: Boolean = true) = staleLocationNotice(
            trip,
            running(trip, NavigationState.NAVIGATING, legIndex)
                .copy(isLocationStale = true, isLocationLost = isLost, hasOldTimes = hasOldTimes),
        )

        assertEquals("the walk to a ride with a departure time", NavigationCopy.TIMETABLE_WITHOUT_LOCATION, notice(0))
        assertEquals("a ride with an arrival time", NavigationCopy.TIMETABLE_WITHOUT_LOCATION, notice(1))
        assertEquals("the walk to a ride without a timetable", NavigationCopy.WAITING_FOR_LOCATION, notice(2))
        assertEquals("a ride without a timetable", NavigationCopy.WAITING_FOR_LOCATION, notice(3))
        assertEquals("the walk to a chosen place", NavigationCopy.WAITING_FOR_LOCATION, notice(4))
        assertEquals("a ride that has left without the user", NavigationCopy.WAITING_FOR_LOCATION, notice(1, hasOldTimes = true))
        assertEquals("a trip that has just gone on", NavigationCopy.WAITING_FOR_LOCATION, notice(0, isLost = false))
        val onTheOneBefore = running(trip, NavigationState.NAVIGATING, 1).copy(isLocationStale = true, isLocationLost = true, isOnEarlierRide = true)
        assertEquals("the timetable is not that of the ride they sit in", NavigationCopy.WAITING_FOR_LOCATION, staleLocationNotice(trip, onTheOneBefore))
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
}
