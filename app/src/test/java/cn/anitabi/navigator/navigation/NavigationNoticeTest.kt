package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.navigation.PlaceClock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notification says what is ahead, so that nobody has to open the app for it. */
@OptIn(ExperimentalCoroutinesApi::class)
class NavigationNoticeTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val phoneThere = PlaceClock(tokyo) { tokyo }
    private val beforeTheRide = Instant.parse("2026-12-22T01:20:00Z")
    private val onTheRide = Instant.parse("2026-12-22T01:40:00Z")

    private val road = testTrip(TravelMode.WALK, walkLeg(to = "神社"), walkLeg(to = "海港"))
    private val left = Guidance(TurnKind.LEFT, "向左转，进入中山路", distanceMeters = 124.0)

    private val train = ride(line = "中央线", direction = "高尾", from = "东京站", to = "四谷站").copy(
        departureTime = "2026-12-22T10:27:00+09:00",
        arrivalTime = "2026-12-22T10:52:00+09:00",
        departureTimeZone = "Asia/Tokyo",
        arrivalTimeZone = "Asia/Tokyo",
    )
    private val byTrain = testTrip(
        TravelMode.TRANSIT, walkLeg("向左转，进入站前通"), rideLeg(train), walkLeg("步行至神社", to = "神社"), walkLeg(to = "海港"),
    )

    @Test
    fun `on a road it tells the next turn, the place ahead and how many are reached`() {
        val notice = road.noticeAt(0, guidance = left)

        assertEquals("120 米后向左转，进入中山路", notice.title)
        assertEquals("下一站 神社 · 已到 0 / 2 个地点", notice.text)
        assertNull("all has been said", notice.words)
        assertNull("only a place can be left", notice.goOnLabel)
        assertTrue(notice.canEnd)
    }

    @Test
    fun `words for a whole way are not told as if they came after the distance`() {
        val alongTheRoad = Guidance(TurnKind.RIGHT, "沿人民路步行300米右转", distanceMeters = 90.0, wayMeters = 300.0)

        assertEquals("90 米后右转", road.noticeAt(0, guidance = alongTheRoad).title)
        assertEquals("沿人民路步行300米右转", road.noticeAt(0, guidance = alongTheRoad.copy(turn = null)).title)
    }

    @Test
    fun `what Google writes below a turn does not follow it into the title`() {
        val roadworks = left.copy(instruction = "${left.instruction}\n前方施工")
        assertEquals("120 米后向左转，进入中山路", road.noticeAt(0, guidance = roadworks).title)
        assertEquals("向左转，进入中山路", road.noticeAt(0, guidance = roadworks.copy(distanceMeters = null)).title)
    }

    @Test
    fun `after the last turn the place is ahead, also while that turn is still being made`() {
        val lastTurn = Guidance(TurnKind.ARRIVE, "向左转", distanceMeters = 60.0, isInstructionAhead = false)
        assertEquals("60 米后到达 神社", road.noticeAt(0, guidance = lastTurn).title)
    }

    @Test
    fun `without a fresh position nobody can say how far the turn is`() {
        assertEquals("向左转，进入中山路", road.noticeAt(0, guidance = left) { copy(isLocationStale = true) }.title)
        assertEquals("向左转，进入中山路", road.noticeAt(0, guidance = left.copy(distanceMeters = null)).title)
        assertEquals("the route has no words", "前往 神社", road.noticeAt(0).title)
    }

    @Test
    fun `beside the route it says that a new one is looked for, and then that none was found`() {
        assertEquals(NavigationCopy.REROUTING, road.noticeAt(0, guidance = left, isRerouting = true).title)

        val onTheOldRoute = road.noticeAt(0, guidance = left, problem = NavigationMessageCopy.REROUTE_FAILED)
        assertEquals("120 米后向左转，进入中山路", onTheOldRoute.title)
        assertEquals(NavigationMessageCopy.REROUTE_FAILED, onTheOldRoute.closed)
    }

    @Test
    fun `what went wrong hides neither the way nor the place from whoever opens the notification`() {
        val withOldTimes = byTrain.noticeAt(0, problem = NavigationMessageCopy.REROUTE_FAILED)

        assertEquals(NavigationMessageCopy.REROUTE_FAILED, withOldTimes.closed)
        assertEquals(
            listOf(NavigationMessageCopy.REROUTE_FAILED, "向左转，进入站前通", "下一站 神社 · 已到 0 / 2 个地点"),
            withOldTimes.opened?.lines(),
        )
    }

    @Test
    fun `on foot to a station it tells when the ride leaves, and the way there in the opened notification`() {
        val notice = byTrain.noticeAt(0)

        assertEquals("步行到 东京站 · 10:27 发车", notice.title)
        assertEquals("下一站 神社 · 已到 0 / 2 个地点", notice.text)
        assertEquals("向左转，进入站前通", notice.words)
    }

    @Test
    fun `opened it has room for all that is said, also for a long name of a place`() {
        val byRoad = road.noticeAt(0, guidance = left)
        assertEquals(byRoad.closed, byRoad.opened)
        assertEquals(byRoad.title, byRoad.openedTitle)

        val toTheStation = byTrain.noticeAt(0)
        assertEquals("${toTheStation.words}\n${toTheStation.text}", toTheStation.opened)
        assertNull(road.noticeAt(1, NavigationState.COMPLETED).opened)
    }

    @Test
    fun `a sentence too long for the title is told whole in the opened notification`() {
        val longTurn = left.copy(instruction = "向左转，进入中山北路四段高架桥下的辅路")
        val byRoad = road.noticeAt(0, guidance = longTurn)
        assertEquals("120 米后向左转，进入中山北路四段高架桥下的辅路", byRoad.title)
        assertEquals("closed it says where that leads", byRoad.text, byRoad.closed)
        assertEquals("nothing is said twice", byRoad.text, byRoad.openedTitle)
        assertEquals(byRoad.title, byRoad.opened)

        val withProblem = road.noticeAt(0, guidance = longTurn, problem = NavigationMessageCopy.REROUTE_FAILED)
        assertEquals(listOf(NavigationMessageCopy.REROUTE_FAILED, byRoad.title), withProblem.opened?.lines())
    }

    @Test
    fun `on foot to a place it tells how far that is`() {
        val lastSteps = byTrain.noticeAt(3) { copy(remainingDistanceMeters = 304.0) }
        assertEquals("步行到 海港 · 300 米", lastSteps.title)
        assertNull("the words name the place and no way", lastSteps.words)
        assertEquals("步行到 海港", byTrain.noticeAt(3) { copy(remainingDistanceMeters = 304.0, isLocationStale = true) }.title)
    }

    @Test
    fun `a taxi is on its way to the station of the ride, but the walk to the taxi is not`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg(), taxiLeg(), rideLeg(train), walkLeg(to = "神社"))

        assertEquals("步行到 上车点", trip.noticeAt(0).title)
        assertEquals("打车到 东京站 · 10:27 发车", trip.noticeAt(1).title)
    }

    @Test
    fun `a ride tells its line and when it leaves, and once it has left where to get off`() {
        val waiting = byTrain.noticeAt(1)
        assertEquals("中央线 · 10:27 发车", waiting.title)
        assertEquals("乘坐 中央线，开往 高尾，在 四谷站 下车", waiting.words)

        val riding = byTrain.noticeAt(1, now = onTheRide)
        assertEquals("在 四谷站 下车 · 10:52 到达", riding.title)
        assertEquals("what it was called can still be looked up", waiting.words, riding.words)
        assertEquals("下一站 神社 · 已到 0 / 2 个地点", riding.text)
        val late = byTrain.noticeAt(1, now = Instant.parse("2026-12-22T01:55:00Z"))
        assertEquals("it should have been there three minutes ago", "在 四谷站 下车", late.title)
    }

    /** They wait for a later one, or sit in it, and nobody knows when that gets there. */
    @Test
    fun `whoever has missed a ride is told its line and where to get off, and no time of it`() {
        fun title(now: Instant) = byTrain.noticeAt(1, now = now) { copy(hasOldTimes = true) }.title

        assertEquals("中央线 · 在 四谷站 下车", title(onTheRide))
        assertEquals("中央线 · 在 四谷站 下车", title(onTheRide.plus(Duration.ofHours(2))))
        assertEquals("the next one can still be caught", "中央线 · 10:27 发车", title(beforeTheRide))
    }

    /** They get there before the times of the planned one, so those would let them sleep past their station. */
    @Test
    fun `whoever sits in an earlier ride is told its line and where to get off, and no time of the planned one`() {
        fun title(now: Instant) = byTrain.noticeAt(1, now = now) { copy(isOnEarlierRide = true) }.title

        assertEquals("中央线 · 在 四谷站 下车", title(beforeTheRide))
        assertEquals("中央线 · 在 四谷站 下车", title(onTheRide))
    }

    @Test
    fun `on foot to a ride that is gone it tells how far the station is`() {
        val left = 304.0 + byTrain.legs.drop(1).sumOf(TourLeg::distanceMeters)
        fun title(isOld: Boolean) =
            byTrain.noticeAt(0, now = onTheRide) { copy(remainingDistanceMeters = left, isLocationStale = isOld) }.title

        assertEquals("步行到 东京站 · 300 米", title(isOld = false))
        assertEquals("nothing else is known", "步行到 东京站 · 10:27 发车", title(isOld = true))
        val withoutIt = byTrain.noticeAt(0, now = onTheRide) { copy(isLocationStale = true, hasOldTimes = true) }.title
        assertEquals("a later one goes at another time", "步行到 东京站", withoutIt)
    }

    @Test
    fun `a ride that does not leave today says its day, and so does one that gets there tomorrow`() {
        val theDayBefore = beforeTheRide.minus(Duration.ofDays(1))
        assertEquals("步行到 东京站 · 明天 10:27 发车", byTrain.noticeAt(0, now = theDayBefore).title)
        assertEquals("中央线 · 明天 10:27 发车", byTrain.noticeAt(1, now = theDayBefore).title)

        val overnight = testTrip(TravelMode.TRANSIT, rideLeg(train.copy(arrivalTime = "2026-12-23T06:10:00+09:00"), to = "神社"))
        assertEquals("在 四谷站 下车 · 明天 06:10 到达", overnight.noticeAt(0, now = onTheRide).title)
    }

    @Test
    fun `a ride tells what is known of it`() {
        fun title(ride: TransitLegDetails?) =
            testTrip(TravelMode.TRANSIT, rideLeg(ride, to = "神社")).noticeAt(0, now = onTheRide).title

        assertEquals("中央线 · 在 四谷站 下车", title(train.copy(departureTime = null, arrivalTime = null)))
        assertEquals("在 四谷站 下车", title(train.copy(arrivalTime = null)))
        assertEquals("中央线 · 10:27 发车", title(train.copy(arrivalStop = " ")))
        assertEquals(TransitCopy.SUBWAY, title(ride()))
        assertEquals(TransitCopy.TRANSIT, title(null))
    }

    @Test
    fun `a ride that does not run is no ride to catch`() {
        val cancelled = testTrip(TravelMode.TRANSIT, walkLeg(), rideLeg(train.copy(cancelled = true)), walkLeg(to = "神社"))

        assertEquals("步行到 东京站", cancelled.noticeAt(0).title)
        assertEquals(NavigationCopy.CANCELLED, cancelled.noticeAt(1).title)
        assertNull(cancelled.noticeAt(1).words)
    }

    @Test
    fun `a phone that keeps the time of home is told whose time it is`() {
        val phoneAtHome = PlaceClock(tokyo) { ZoneId.of("Asia/Shanghai") }

        assertEquals("步行到 东京站 · 当地时间 10:27 发车", byTrain.noticeAt(0, clock = phoneAtHome).title)
        assertEquals("在 四谷站 下车 · 当地时间 10:52 到达", byTrain.noticeAt(1, now = onTheRide, clock = phoneAtHome).title)
    }

    @Test
    fun `where one part of the way ends and the next begins there is nothing in between`() {
        assertEquals(byTrain.noticeAt(0).title, byTrain.noticeAt(0, NavigationState.ARRIVING).title)
        assertEquals(byTrain.noticeAt(1), byTrain.noticeAt(0, NavigationState.NEXT_STOP))
    }

    @Test
    fun `what has just happened stands before what comes`() {
        assertEquals("准备在 四谷站 下车", byTrain.noticeAt(1, NavigationState.ARRIVING, now = onTheRide).title)
        assertEquals("已到 神社", byTrain.noticeAt(2, NavigationState.ARRIVING).title)
        assertEquals("前往 海港", byTrain.noticeAt(2, NavigationState.NEXT_STOP).title)
    }

    @Test
    fun `at a place it says what comes next and can be left from there`() {
        val notice = road.noticeAt(0, NavigationState.DWELLING, reached = setOf("神社"))

        assertEquals("已到 神社", notice.title)
        assertEquals("下一站 海港 · 已到 1 / 2 个地点", notice.text)
        assertNull(notice.words)
        assertEquals(NavigationCopy.GO_ON, notice.goOnLabel)
    }

    @Test
    fun `a stay that goes on after the app was closed says where it is and what is left`() {
        // Only the rest is planned again then, and the stay belongs to none of its parts.
        val rest = road.copy(legs = road.legs.drop(1))
        val notice = rest.noticeAt(-1, NavigationState.DWELLING, reached = setOf("神社"))

        assertEquals("已到 神社", notice.title)
        assertEquals("下一站 海港 · 已到 1 / 2 个地点", notice.text)
        assertEquals(NavigationCopy.GO_ON, notice.goOnLabel)
    }

    /** Android lays them out from the left, so "结束" slides to where "去下一站" began. */
    @Test
    fun `the second of two quick taps on the way on does not end the trip`() {
        val atPlace = road.noticeAt(0, NavigationState.DWELLING, reached = setOf("神社"))
        val onTheWay = road.noticeAt(1, reached = setOf("神社"))
        assertEquals(listOf(NavigationCopy.GO_ON, NavigationCopy.END_NOW), atPlace.buttons)
        assertEquals(listOf(NavigationCopy.END_NOW), onTheWay.buttons)

        val rest = TapRest()
        rest.show(atPlace.buttons, nowMillis = 10_000)
        rest.show(onTheWay.buttons, nowMillis = 60_000)
        assertFalse(rest.isOver(60_200))
        rest.show(onTheWay.copy(title = "再走 80 米").buttons, nowMillis = 60_400)
        assertTrue("other words on the way hold nothing back", rest.isOver(60_600))
    }

    @Test
    fun `at the last place it says so, unless the way leads back to the start`() {
        val everyPlace = setOf("神社", "海港")
        val last = road.noticeAt(1, NavigationState.DWELLING, reached = everyPlace)
        assertEquals("这是最后一站 · 已到 2 / 2 个地点", last.text)
        assertEquals(NavigationCopy.FINISH, last.goOnLabel)

        val roundTrip = testTrip(TravelMode.WALK, walkLeg(to = "神社"), walkLeg(to = "海港"), walkLeg())
        val beforeTheWayBack = roundTrip.noticeAt(1, NavigationState.DWELLING, reached = everyPlace)
        assertEquals("回到起点 · 已到 2 / 2 个地点", beforeTheWayBack.text)
        assertEquals(NavigationCopy.GO_ON, beforeTheWayBack.goOnLabel)
        assertEquals("回到起点 · 已到 2 / 2 个地点", roundTrip.noticeAt(2, reached = everyPlace).text)
    }

    @Test
    fun `at the last place it leads on to a start that was left out`() {
        val start = PilgrimagePoint("start", "车站", road.legs.first().from)
        val fromStart = road.copy(
            selectedPoints = listOf(start) + road.selectedPoints, orderedPoints = listOf(start) + road.orderedPoints, initialStart = start.coordinate,
        )
        fun at(state: NavigationState) = fromStart.noticeAt(1, state, reached = setOf("神社", "海港"), isStartAStop = true)

        val last = at(NavigationState.DWELLING)
        assertEquals("下一站 车站 · 已到 2 / 3 个地点", last.text)
        assertEquals(NavigationCopy.GO_ON, last.goOnLabel)
        assertEquals("前往 车站", at(NavigationState.NEXT_STOP).title)
    }

    @Test
    fun `a trip that is over offers nothing any more`() {
        val notice = road.noticeAt(1, NavigationState.COMPLETED, reached = setOf("神社", "海港"))
        assertEquals(NavigationNotice(NavigationCopy.FINISHED), notice)
    }

    @Test
    fun `while a trip gets ready it says what for, and it can be ended`() {
        val waiting = road.copy(legs = emptyList())
        val afterTheFirst = NavigationProgress(road.id, legIndex = -1, completedPointIds = setOf("神社"), state = NavigationState.DWELLING)
        val state = navigationRuntimeWhilePreparing(NavigationRuntimeState(), waiting, afterTheFirst, NavigationMessageCopy.LOCATING)

        assertEquals(
            NavigationNotice(NavigationMessageCopy.LOCATING, "下一站 海港 · 已到 1 / 2 个地点", canEnd = true),
            preparingNotice(state),
        )
    }

    @Test
    fun `before a trip is known it says nothing of another one`() {
        val nothingYet = NavigationNotice(NavigationMessageCopy.PREPARING)
        val stoppedBefore = navigationRuntimeAfterRefusedStart(NavigationRuntimeState(), road, NavigationMessageCopy.REOPEN_APP)

        assertEquals(nothingYet, preparingNotice(NavigationRuntimeState()))
        assertEquals(nothingYet, preparingNotice(stoppedBefore))
        assertNull("how far it is nobody knows yet", preparingNotice(navigationRuntimeWhilePreparing(NavigationRuntimeState(), road)).text)
    }

    @Test
    fun `it is only put up again when it says something new`() {
        val posted = mutableListOf<String>()
        val board = NoticeBoard<NavigationNotice> { posted += it.title }

        board.isUp(NavigationNotice("准备"))
        board.show(NavigationNotice("准备"))
        assertEquals(emptyList<String>(), posted)

        board.show(NavigationNotice("左转"))
        board.show(NavigationNotice("左转"))
        board.show(NavigationNotice("右转"))
        board.show(NavigationNotice("左转"))
        assertEquals(listOf("左转", "右转", "左转"), posted)
    }

    /** Android shows the notification a service came to the foreground with on its own time, at times over a newer one. */
    @Test
    fun `what is newer than the notification of the foreground call is put up once more`() = runTest {
        val posted = mutableListOf<String>()
        val board = NoticeBoard<NavigationNotice> { posted += it.title }
        val brought = NavigationNotice("准备")

        board.isUp(brought)
        backgroundScope.launch { board.uncoverNewer(brought) }
        board.show(NavigationNotice("左转"))
        board.show(NavigationNotice("右转"))
        advanceTimeBy(1.minutes)
        assertEquals(listOf("左转", "右转", "右转"), posted)
    }

    @Test
    fun `nothing is put up again when nothing newer was said, or when the notification is gone`() = runTest {
        val posted = mutableListOf<String>()
        val brought = NavigationNotice("准备")
        fun boardAtTheFront() = NoticeBoard<NavigationNotice> { posted += it.title }.also { board ->
            board.isUp(brought)
            backgroundScope.launch { board.uncoverNewer(brought) }
        }

        boardAtTheFront()
        boardAtTheFront().takeDown()
        advanceTimeBy(1.minutes)
        assertEquals(emptyList<String>(), posted)
    }

    @Test
    fun `a notification that was taken down is put up again though it says the same`() {
        val posted = mutableListOf<String>()
        val board = NoticeBoard<NavigationNotice> { posted += it.title }

        board.show(NavigationNotice("左转"))
        board.takeDown()
        board.show(NavigationNotice("左转"))
        assertEquals(listOf("左转", "左转"), posted)
    }

    private fun TourPlan.noticeAt(
        legIndex: Int,
        state: NavigationState = NavigationState.NAVIGATING,
        reached: Set<String> = emptySet(),
        guidance: Guidance? = null,
        isRerouting: Boolean = false,
        problem: String? = null,
        now: Instant = beforeTheRide,
        clock: PlaceClock = phoneThere,
        isStartAStop: Boolean = false,
        change: NavigationUpdate.() -> NavigationUpdate = { this },
    ): NavigationNotice {
        val update = updateAt(legIndex, state, reached = reached).copy(guidance = guidance)
            .let { it.copy(progress = it.progress.copy(isStartAStop = isStartAStop)) }.change()
        val sentence = navigationSentence(this, update)
        val shown = navigationRuntimeWhileGuiding(NavigationRuntimeState(), this, update, sentence, isRerouting, problem)
        return navigationNotice(this, shown, sentence, clock, now)
    }
}
