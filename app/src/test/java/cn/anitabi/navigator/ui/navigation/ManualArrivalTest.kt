package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.a
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.b
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.plan
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.ride
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.running
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.transitPlan
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.walk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualArrivalTest {
    private val road = plan()
    private val moving = running(road, NavigationState.NAVIGATING).copy(
        currentLocation = GeoPoint(1.095, 1.1), currentLocationAccuracyMeters = 5.0,
        remainingDistanceMeters = 900.0,
    )

    @Test fun appGuidanceUsesStraightDistanceToTheActualEndOfThisLeg() {
        val target = requireNotNull(arrivalTarget(road, moving))
        assertEquals("Stop A", target.name)
        assertEquals(556.0, requireNotNull(target.meters), 1.0)
        assertEquals(0.0, arrivalTarget(road, moving.copy(currentLocation = a.coordinate))?.meters)
    }

    @Test fun uncertainPositionsAlwaysNeedExplicitConfirmation() {
        listOf(moving.copy(isLocationStale = true), moving.copy(isLocationLost = true),
            moving.copy(isExactLocationMissing = true), moving.copy(currentLocation = null),
            moving.copy(currentLocationAccuracyMeters = null), moving.copy(currentLocationAccuracyMeters = 80.0)
        ).forEach { assertNull(arrivalTarget(road, it)?.meters) }
    }

    @Test fun anOldConfirmationExpiresOnPauseRerouteOrLegChange() {
        val original = requireNotNull(arrivalKey(road, moving))
        val step = requireNotNull(moving.progress)
        assertNull(arrivalKey(road, moving.copy(progress = step.copy(isPaused = true))))
        assertNull(arrivalKey(road, moving.copy(progress = step.copy(state = NavigationState.ARRIVING))))
        assertNull(arrivalKey(road, moving.copy(isRerouting = true)))
        assertEquals(false, original == arrivalKey(road, moving.copy(progress = step.copy(legIndex = 1))))
        assertEquals(original, arrivalKey(road, moving.copy(currentLocation = a.coordinate)))
    }

    @Test fun transfersNameTheStationAndDoNotPromiseAVisitAtTheFinalPlace() {
        val route = transitPlan(walk(), ride(TransitLegDetails("RAIL", departureStop = "东站", arrivalStop = "西站")),
            walk(to = b))
        fun at(index: Int) = arrivalTarget(route, running(route, NavigationState.NAVIGATING, index))
        assertEquals(ArrivalTarget("东站", true, null), at(0))
        assertEquals(ArrivalTarget("西站", true, null), at(1))
        assertEquals(ArrivalTarget("Stop B", false, null), at(2))
        assertNull(at(3))
    }
}
