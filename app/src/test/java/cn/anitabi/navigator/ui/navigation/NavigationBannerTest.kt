package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.NoticePresentation
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy
import java.time.Instant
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
    fun `what a route service adds below the turn is kept apart from it`() {
        val words = "左转，进入合成路\r\n前方施工\n\n  经过合成便利店（路左侧 100 米） "
        val banner = banner(road, onTheRoad.copy(guidance = guidance(TurnKind.LEFT, words, 120.0, then = TurnKind.RIGHT)))

        assertEquals("左转，进入合成路", banner.text)
        assertEquals(listOf("前方施工", "经过合成便利店（路左侧 100 米）"), banner.more)
        assertEquals(
            "nothing of it is lost to a screen reader",
            "120 米后左转，进入合成路，前方施工，经过合成便利店（路左侧 100 米），然后右转",
            banner.description,
        )
        assertEquals("one line has nothing below it", emptyList<String>(), banner(road, onTheRoad).more)
    }

    /** AMap tells the whole way up to a turn with its length, and that is right only where the way begins. */
    @Test
    fun `beside the distance left the words do not hold the length of the whole way`() {
        fun alongTheWay(words: String, meters: Double? = 30.0) =
            banner(road, onTheRoad.copy(guidance = Guidance(TurnKind.RIGHT, words, meters, wayMeters = 474.0)))

        val riding = alongTheWay("沿合成路骑行474米右转")
        assertEquals("30 米", riding.figure)
        assertEquals("沿合成路骑行，右转", riding.text)
        assertEquals("30 米后沿合成路骑行，右转", riding.description)
        assertEquals("向北步行，向右前方行走", alongTheWay("向北步行80米向右前方行走").text)
        assertEquals("向北行驶", alongTheWay("向北行驶1.2公里").text)
        assertEquals("with no distance it is all there is to know", "沿合成路骑行474米右转", alongTheWay("沿合成路骑行474米右转", meters = null).text)

        val turnAlone = guidance(TurnKind.LEFT, "左转，行驶100米后有台阶", 120.0)
        assertEquals("another service tells only the turn", "左转，行驶100米后有台阶", banner(road, onTheRoad.copy(guidance = turnAlone)).text)
    }

    @Test
    fun `on the last way it still says on which side the place is`() {
        val banner = banner(road, onTheRoad.copy(guidance = guidance(TurnKind.ARRIVE, "右转，进入合成路\n目的地在左侧", 60.0)))

        assertEquals("到达 Stop A", banner.text)
        assertEquals("60 米后到达 Stop A，目的地在左侧", banner.description)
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
    fun `a ride names its line, when it leaves, which way it goes and where to get off`() {
        val ride = TransitLegDetails(
            vehicleMode = "SUBWAY", line = "2 号线", direction = "东站", departureStop = "南站", arrivalStop = "北站",
            stopCount = 4, departureTime = "2026-12-17T10:27:00+09:00",
        )
        val plan = transitPlan(ride)

        val banner = banner(plan, located(plan, legIndex = 1))
        assertEquals(BannerSign.Ride(TransitVehicle.SUBWAY), banner.sign)
        assertEquals("2 号线 · 10:27 发车", banner.figure)
        assertEquals("which side of the platform comes first", "开往 东站，坐 4 站，在 北站 下车", banner.text)
        assertEquals("the word for the picture is read aloud", "地铁 2 号线 · 10:27 发车，${banner.text}", banner.description)
        assertNull(banner.note)
        val theEveningBefore = banner(plan, located(plan, legIndex = 1), at = "2026-12-16T21:00:00+09:00")
        assertEquals("2 号线 · 明天 10:27 发车", theEveningBefore.figure)
        val circular = transitPlan(ride.copy(direction = null, stopCount = null))
        assertEquals("在 北站 下车", banner(circular, located(circular, legIndex = 1)).text)

        val cancelled = transitPlan(ride.copy(cancelled = true))
        val note = requireNotNull(banner(cancelled, located(cancelled, legIndex = 1)).note)
        assertEquals(NavigationCopy.CANCELLED, note.text)
        assertTrue(note.isWarning)
    }

    @Test
    fun `a late train and a disruption are told on the way to it and on it`() {
        fun at(clock: String) = "2026-12-17T$clock:00+09:00"
        val late = TransitLegDetails(
            vehicleMode = "TRAIN", line = "合成线", departureStop = "南站", arrivalStop = "北站", realtime = true,
            departureTime = at("10:31"), scheduledDepartureTime = at("10:27"), arrivalTime = at("10:50"), scheduledArrivalTime = at("10:48"),
        )
        val plan = transitPlan(late)
        assertEquals(BannerNote("晚点 4 分，原定 10:27", isWarning = true), banner(plan, located(plan)).note)
        assertEquals(BannerNote("晚点 4 分，原定 10:27", isWarning = true), banner(plan, located(plan, legIndex = 1)).note)
        val underWay = banner(plan, located(plan, legIndex = 1), at = at("10:40"))
        assertEquals("from then on the arrival counts", BannerNote("晚点 2 分，原定 10:48", isWarning = true), underWay.note)

        val onTime = late.copy(departureTime = at("10:27"))
        assertNull(banner(transitPlan(onTime), located(transitPlan(onTime))).note)
        for (kind in listOf(NoticePresentation.INFORMATION, NoticePresentation.GOOGLE_WARNING, NoticePresentation.GOOGLE_INFO)) {
            val related = transitPlan(onTime.copy(notices = listOf(RideNotice("京成线：暂停运行", presentation = kind))))
            assertNull(banner(related, located(related)).note)
        }
        val disrupted = transitPlan(onTime.copy(notices = listOf(RideNotice("合成线部分停运", presentation = NoticePresentation.RIDE_WARNING))))
        assertEquals(BannerNote("合成线部分停运", isWarning = true), banner(disrupted, located(disrupted)).note)
    }

    /** They wait for a later one, or sit in it, and the times on the sign of the station are others. */
    @Test
    fun `a ride that has left without the user is named without its times`() {
        val ride = TransitLegDetails(
            vehicleMode = "SUBWAY", line = "2 号线", direction = "东站", arrivalStop = "北站", departureTime = "2026-12-17T10:27:00+09:00",
        )
        val plan = transitPlan(ride)
        val missedIt = located(plan, legIndex = 1).copy(hasOldTimes = true)

        val gone = banner(plan, missedIt, at = "2026-12-17T10:30:10+09:00")
        assertEquals("2 号线", gone.figure)
        assertEquals("开往 东站，在 北站 下车", gone.text)
        assertEquals("the next one can still be caught", "2 号线 · 10:27 发车", banner(plan, missedIt).figure)
        val onIt = located(plan, legIndex = 1)
        assertEquals("whoever sits in it knows it by its times", "2 号线 · 10:27 发车", banner(plan, onIt, at = "2026-12-17T10:30:10+09:00").figure)

        val onTheOneBefore = banner(plan, onIt.copy(isOnEarlierRide = true))
        assertEquals("the planned one is still to leave", "2 号线", onTheOneBefore.figure)
        assertEquals("开往 东站，在 北站 下车", onTheOneBefore.text)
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
    fun `a ride of which nothing more is known is still no walk`() {
        val plan = transitPlan(null)

        assertEquals("步行到 出发站", banner(plan, located(plan)).text)
        val ride = banner(plan, located(plan, legIndex = 1).copy(remainingDistanceMeters = 900.0))
        assertEquals(BannerSign.Ride(TransitVehicle.OTHER), ride.sign)
        assertEquals("公共交通", ride.figure)
        assertEquals("公共交通，在 到达站 下车", ride.description)
    }

    @Test
    fun `a taxi has its own sign, and a walk to it leads to where it waits`() {
        val details = TransitLegDetails(vehicleMode = "TRAIN", departureStop = "南站")
        val plan = with(NavigationFixtures) { transitPlan(walk(), taxi(), walk(), ride(details), taxi(to = a)) }

        assertEquals("步行到 上车点", banner(plan, located(plan)).text)
        val toStation = banner(plan, located(plan, legIndex = 1).copy(remainingDistanceMeters = 1_204.0))
        assertEquals(BannerSign.Taxi, toStation.sign)
        assertEquals("打车到 南站，1.2 公里", toStation.description)
        assertEquals("the last steps from the taxi", "步行到 南站", banner(plan, located(plan, legIndex = 2)).text)
        assertEquals("打车到 Stop A", banner(plan, located(plan, legIndex = 4)).text)
    }

    @Test
    fun `a walk that is cut into several legs is one walk`() {
        val details = TransitLegDetails(vehicleMode = "SUBWAY", departureStop = "南站")
        val plan = with(NavigationFixtures) { transitPlan(walk(200.0), walk(150.0), ride(details, 4_000.0), walk(100.0, to = a)) }

        val banner = banner(plan, located(plan).copy(remainingDistanceMeters = 4_400.0))
        assertEquals("步行到 南站", banner.text)
        assertEquals("what is left of both pieces", "300 米", banner.figure)
    }

    @Test
    fun `a ride that is planned again keeps showing the ride`() {
        val plan = transitPlan(TransitLegDetails(vehicleMode = "SUBWAY", line = "2 号线"))
        val banner = banner(plan, located(plan, legIndex = 1).copy(isRerouting = true))
        assertEquals("2 号线", banner.figure)
        assertFalse(banner.text == NavigationCopy.REROUTING)
    }

    private fun banner(plan: TourPlan, state: NavigationRuntimeState, at: String = "2026-12-17T10:20:00+09:00") =
        requireNotNull(navigationBanner(plan, state, now = Instant.parse(at)))

    private fun guidance(turn: TurnKind?, words: String, meters: Double?, then: TurnKind? = null) =
        Guidance(turn = turn, instruction = words, distanceMeters = meters, then = then, isInstructionAhead = true)

    private fun located(plan: TourPlan, state: NavigationState = NavigationState.NAVIGATING, legIndex: Int = 0) =
        NavigationFixtures.running(plan, state, legIndex).copy(currentLocation = GeoPoint(1.0, 1.0))

    /** A walk to the station, a ride and a walk to the place. */
    private fun transitPlan(ride: TransitLegDetails?): TourPlan =
        with(NavigationFixtures) { transitPlan(walk(), ride(ride), walk(to = a)) }
}
