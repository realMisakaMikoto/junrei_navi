package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationBannerTest {
    private val road = NavigationFixtures.plan()
    private val onTheRoad = located(road).copy(
        guidance = guidance(TurnKind.LEFT, "左转，进入某某路", 120.0, then = TurnKind.RIGHT),
    )

    @Test
    fun `the next turn says its sign, its distance, its words and what follows`() {
        val banner = banner(road, onTheRoad)

        assertEquals(BannerSign.Turn(TurnKind.LEFT), banner.sign)
        assertEquals("120 米", banner.figure)
        assertEquals("左转，进入某某路", banner.text)
        assertEquals(TurnKind.RIGHT, banner.then)
        assertNull(banner.note)
        assertEquals("120 米后左转，进入某某路，然后右转", banner.description)
    }

    @Test
    fun `a screen reader is told the sign where the words leave it out`() {
        val banner = banner(road, onTheRoad.copy(guidance = guidance(TurnKind.SHARP_RIGHT, "进入某某路", 120.0)))
        assertEquals("120 米后向右急转，进入某某路", banner.description)
    }

    @Test
    fun `a turn nobody knows keeps its words and gets no arrow`() {
        val banner = banner(road, onTheRoad.copy(guidance = guidance(null, "向前走", 80.0)))
        assertEquals(BannerSign.Turn(null), banner.sign)
        assertEquals("80 米后向前走", banner.description)

        val silent = banner(road, onTheRoad.copy(guidance = guidance(null, "", 80.0)))
        assertEquals("注意路口", silent.text)
    }

    @Test
    fun `after the last turn the place itself is ahead, under its own name`() {
        val named = road.copy(selectedPoints = road.selectedPoints.map { it.copy(name = "《作品》· ${it.name}") })
        val banner = banner(named, located(named).copy(guidance = guidance(TurnKind.ARRIVE, "右转", 60.0)))

        assertEquals("到达 Stop A", banner.text)
        assertEquals("60 米后到达 Stop A", banner.description)
    }

    @Test
    fun `an old position no longer says how far the turn is`() {
        val banner = banner(road, onTheRoad.copy(isLocationStale = true))

        assertNull(banner.figure)
        assertEquals(BannerNote(NavigationCopy.WAITING_FOR_LOCATION), banner.note)
    }

    @Test
    fun `before the first position the banner says that it waits for one`() {
        val banner = banner(road, onTheRoad.copy(currentLocation = null, guidance = guidance(TurnKind.LEFT, "左转", null)))
        assertNull(banner.figure)
        assertEquals(NavigationCopy.WAITING_FOR_LOCATION, banner.note?.text)
    }

    @Test
    fun `without guidance the banner names the place`() {
        assertEquals("前往 Stop A", banner(road, located(road)).text)
        assertEquals("继续直走", banner(road, located(road).copy(instruction = "继续直走")).text)
        assertEquals("到达 Stop A", banner(road, located(road, NavigationState.ARRIVING)).text)
        assertEquals("the one after the place just left", "前往 Stop B", banner(road, located(road, NavigationState.NEXT_STOP)).text)
    }

    @Test
    fun `a route that is planned again comes before the old turn, and a new problem shows below it`() {
        assertEquals(NavigationCopy.REROUTING, banner(road, onTheRoad.copy(isRerouting = true)).text)

        val failed = requireNotNull(navigationBanner(road, onTheRoad, problem = "网络不可用"))
        assertEquals(BannerNote("网络不可用", isWarning = true), failed.note)
        assertEquals("左转，进入某某路", failed.text)
    }

    @Test
    fun `there is no banner where nothing is to be done next`() {
        listOf(NavigationState.PLANNED, NavigationState.DWELLING, NavigationState.COMPLETED, NavigationState.ENDED).forEach { state ->
            assertNull("$state", navigationBanner(road, located(road, state)))
        }
        assertNull("not running", navigationBanner(road, onTheRoad.copy(isRunning = false)))
        val external = road.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertNull("a map app guides", navigationBanner(external, located(external)))
    }

    @Test
    fun `a ride names its line, when it leaves and where to get off`() {
        val ride = TransitLegDetails(
            vehicleMode = "SUBWAY", line = "2 号线", departureStop = "南站", arrivalStop = "北站", stopCount = 4,
            departureTime = "2026-12-17T10:27:00+09:00",
        )
        val plan = transitPlan(ride)

        val banner = banner(plan, located(plan, legIndex = 1))
        assertEquals(BannerSign.Ride(TransitVehicle.SUBWAY), banner.sign)
        assertEquals("2 号线 · 10:27 发车", banner.figure)
        assertEquals("坐 4 站，在 北站 下车", banner.text)
        assertEquals("the word for the picture is read aloud", "地铁 2 号线 · 10:27 发车，坐 4 站，在 北站 下车", banner.description)
        assertNull(banner.note)

        val cancelled = transitPlan(ride.copy(cancelled = true))
        val note = requireNotNull(banner(cancelled, located(cancelled, legIndex = 1)).note)
        assertEquals(NavigationCopy.CANCELLED, note.text)
        assertTrue(note.isWarning)
    }

    @Test
    fun `a walk leads to the station of the next ride and then to the place`() {
        val plan = transitPlan(TransitLegDetails(vehicleMode = "SUBWAY", departureStop = "南站"))

        val toStation = banner(plan, located(plan).copy(remainingDistanceMeters = 352.0))
        assertEquals(BannerSign.Walk, toStation.sign)
        assertEquals("350 米", toStation.figure)
        assertEquals("步行到 南站", toStation.text)
        assertEquals("步行到 Stop A", banner(plan, located(plan, legIndex = 2)).text)

        // A round trip ends with a walk that no chosen place and no station waits for.
        val roundTrip = plan.copy(legs = plan.legs.dropLast(1) + plan.legs.last().copy(destinationPointId = null))
        assertEquals("步行到 起点", banner(roundTrip, located(roundTrip, legIndex = 2)).text)
    }

    @Test
    fun `a ride that is planned again keeps showing the ride`() {
        val plan = transitPlan(TransitLegDetails(vehicleMode = "SUBWAY", line = "2 号线"))
        val banner = banner(plan, located(plan, legIndex = 1).copy(isRerouting = true))
        assertEquals("2 号线", banner.figure)
        assertFalse(banner.text == NavigationCopy.REROUTING)
    }

    private fun banner(plan: TourPlan, state: NavigationRuntimeState) = requireNotNull(navigationBanner(plan, state))

    private fun guidance(turn: TurnKind?, words: String, meters: Double?, then: TurnKind? = null) =
        Guidance(turn = turn, instruction = words, distanceMeters = meters, then = then, isInstructionAhead = true)

    private fun located(plan: TourPlan, state: NavigationState = NavigationState.NAVIGATING, legIndex: Int = 0) =
        NavigationFixtures.running(plan, state, legIndex).copy(currentLocation = GeoPoint(1.0, 1.0))

    /** A walk to the station, a ride and a walk to the place. */
    private fun transitPlan(ride: TransitLegDetails): TourPlan = with(NavigationFixtures) {
        plan(
            legs = listOf(leg(start, a, null), leg(start, a, null).copy(transit = ride), leg(start, a, a.id)),
            mode = TravelMode.TRANSIT,
        ).let { plan -> plan.copy(legs = plan.legs.map { if (it.transit == null) it.copy(mode = TravelMode.WALK) else it }) }
    }
}
