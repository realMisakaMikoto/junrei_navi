package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.externalTripInstruction
import cn.anitabi.navigator.navigation.navigationRuntimeWhileGuiding
import cn.anitabi.navigator.navigation.navigationRuntimeWhilePreparing
import cn.anitabi.navigator.navigation.navigationSentence
import cn.anitabi.navigator.navigation.withPositionUnwatched
import cn.anitabi.navigator.navigation.withoutNewFix
import cn.anitabi.navigator.ui.copy.NavigationCopy
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The banner is where the user looks first: the card says only what the banner leaves out. */
class CardWordsTest {
    private val fixtures = NavigationFixtures
    private val timed = TransitLegDetails(
        vehicleMode = "SUBWAY", line = "丸之内线", departureStop = "南站", arrivalStop = "北站",
        departureTime = "2026-12-22T14:56:00+09:00", arrivalTime = "2026-12-22T15:10:00+09:00",
    )
    private val road = fixtures.plan()
    private val trip = tripWith(timed)

    @Test
    fun `the words of a turn and of a ride stand in the banner alone`() {
        assertNull(words(road, "左转，进入某某路"))
        assertNull(words(trip, "丸之内线 · 开往 池袋", legIndex = 1))
        assertNull("the ride that comes to its station", words(trip, "即将到达本段终点，请准备下车或换乘", 1, NavigationState.ARRIVING))
    }

    @Test
    fun `on the walk to a station the card adds which way to go`() {
        assertEquals("向北走，在便利店左转", words(trip, "向北走，在便利店左转"))
        assertNull("the banner names the station", words(trip, "步行至南站"))
        assertNull(words(trip, "步行前往下一站"))
        assertNull(words(trip, "步行到 Stop A", legIndex = 2))
    }

    @Test
    fun `a card that lies on the banner says in its place what is ahead`() {
        val turn = Guidance(TurnKind.LEFT, "左转，进入合成路\n前方施工", 120.0, then = TurnKind.RIGHT)
        val onTheRoad = moving(road, "120 米后，左转").copy(guidance = turn)
        assertEquals("120 米后左转，进入合成路，前方施工，然后右转", covered(road, onTheRoad))
        assertEquals("the remark has a place of its own", "左转，进入合成路，前方施工，然后右转", covered(road, onTheRoad.copy(isLocationStale = true)))
        assertEquals(NavigationCopy.REROUTING, covered(road, onTheRoad.copy(isRerouting = true)))
        assertEquals("步行到 南站，350 米", covered(trip, moving(trip, "").copy(remainingDistanceMeters = 352.0)))
    }

    @Test
    fun `a ride needs no words beside its timetable`() {
        assertNull(covered(trip, moving(trip, "", legIndex = 1)))
        val unknown = with(fixtures) { transitPlan(walk(), ride(null), walk(to = a)) }
        assertEquals("公共交通，在 到达站 下车", covered(unknown, moving(unknown, "", legIndex = 1)))
        assertEquals("the walk after it", "步行到 Stop A", covered(trip, moving(trip, "", legIndex = 2)))
    }

    @Test
    fun `without a banner the card has the words`() {
        val paused = "导航已暂停"
        assertEquals(paused, cardInstruction(road, moving(road, paused).copy(isRunning = false)))
        assertEquals(paused, cardInstruction(trip, moving(trip, paused, legIndex = 1).copy(isRunning = false)))
        val external = road.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertEquals("在地图应用里跟着走", words(external, "在地图应用里跟着走"))
        assertNull("the title says where the user is", words(road, "已到达，开始停留", state = NavigationState.DWELLING))
    }

    @Test
    fun `nothing stands on the card twice`() {
        val waiting = road.copy(legs = emptyList())
        val failed = moving(waiting, "路线没有刷新").copy(isRunning = false, errorMessage = "路线没有刷新")
        assertNull("the problem has a place of its own", cardInstruction(waiting, failed))
        assertEquals("路线没有刷新", cardInstruction(waiting, failed.copy(errorMessage = null)))
        assertNull(cardInstruction(waiting, failed.copy(instruction = NavigationCopy.RECOVER_TITLE)))
    }

    @Test
    fun `the end of a trip is told by the title alone`() {
        val inAMapApp = road.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        listOf(road, trip, inAMapApp).forEach { plan ->
            listOf(NavigationState.COMPLETED, NavigationState.ENDED).forEach { end ->
                val over = moving(plan, "", plan.legs.lastIndex, end)
                val told = over.copy(instruction = whatIsSaid(plan, over), isRunning = false)
                assertEquals("${plan.mode} $end", navigationHeadline(plan, told), told.instruction)
                assertNull(cardInstruction(plan, told))
                assertNull(navigationStatusLine(plan, told))
                assertEquals(emptyList<String>(), cardNotices(plan, told))
            }
        }
    }

    @Test
    fun `a missing position is told by the banner, and by the card only when the banner has worse news`() {
        val stale = moving(trip, "", legIndex = 1).withoutNewFix(isLost = true)
        assertEquals(NavigationCopy.TIMETABLE_WITHOUT_LOCATION, navigationBanner(trip, stale)?.note?.text)
        assertEquals(emptyList<String>(), cardNotices(trip, stale))

        val cancelled = tripWith(timed.copy(cancelled = true))
        val both = moving(cancelled, "", legIndex = 1).withoutNewFix(isLost = true)
        assertEquals(NavigationCopy.CANCELLED, navigationBanner(cancelled, both)?.note?.text)
        assertEquals(listOf(NavigationCopy.TIMETABLE_WITHOUT_LOCATION), cardNotices(cancelled, both))
    }

    @Test
    fun `a trip that goes on waits for a position before it blames the reception`() {
        val begins = OffsetDateTime.parse(timed.departureTime).toInstant().toEpochMilli() - 600_000L
        val stopped = moving(trip, "").copy(isRunning = false)
        val stories = mapOf("ended a moment ago" to stopped, "refused without the location" to stopped.copy(currentLocation = null))
        stories.forEach { (why, before) ->
            val engine = NavigationEngine(trip, NavigationProgress(trip.id))
            var shown = navigationRuntimeWhilePreparing(before.withPositionUnwatched(), trip)
            fun noteAfter(update: NavigationUpdate): String? {
                shown = navigationRuntimeWhileGuiding(shown, trip, update)
                return navigationBanner(trip, shown)?.note?.text
            }

            assertEquals(why, NavigationCopy.WAITING_FOR_LOCATION, noteAfter(engine.start()))
            assertEquals(why, NavigationCopy.WAITING_FOR_LOCATION, noteAfter(engine.onTick(begins)))
            assertEquals(why, NavigationCopy.WAITING_FOR_LOCATION, noteAfter(engine.onTick(begins + 30_000L)))
            assertEquals(why, NavigationCopy.TIMETABLE_WITHOUT_LOCATION, noteAfter(engine.onTick(begins + 31_000L)))
            assertNull(why, noteAfter(engine.onLocation(GeoPoint(1.0, 1.0), begins + 32_000L)))
        }
    }

    @Test
    fun `where only a rough position is allowed nobody is told to wait for an exact one`() {
        fun note(plan: TourPlan, legIndex: Int = 0, state: NavigationState = NavigationState.NAVIGATING) =
            navigationBanner(plan, moving(plan, "", legIndex, state).copy(currentLocation = null, isExactLocationMissing = true))?.note

        // The walk to the station and the ride end by the timetable, the walk to the place does not.
        val byTheClock = BannerNote(NavigationCopy.TIMETABLE_WITHOUT_PERMISSION)
        val byHand = BannerNote("没有精确定位权限，到了请点“到达”")
        assertEquals(listOf(byTheClock, byTheClock, byHand), trip.legs.indices.map { note(trip, it) })
        assertEquals("a road has that button all the way as well", byHand, note(road))
        assertTrue(hasArrivalAtHand(road, moving(road, "").copy(currentLocation = null, isExactLocationMissing = true)))
        assertNull("at a place nothing waits for a position", note(road, state = NavigationState.DWELLING))
    }

    @Test
    fun `the card tells it too where the banner has worse news`() {
        val cancelled = tripWith(timed.copy(cancelled = true))
        val both = moving(cancelled, "", legIndex = 1).copy(isLocationStale = true, isExactLocationMissing = true)
        assertEquals(NavigationCopy.CANCELLED, navigationBanner(cancelled, both)?.note?.text)
        assertEquals(listOf(NavigationCopy.TIMETABLE_WITHOUT_PERMISSION), cardNotices(cancelled, both))
        assertEquals("a trip that does not run waits for nothing", emptyList<String>(), cardNotices(cancelled, both.copy(isRunning = false)))
    }

    @Test
    fun `a new plan is told once, and no way was lost on a transit trip`() {
        val planning = moving(road, "").copy(isRerouting = true)
        assertEquals(NavigationCopy.REROUTING, navigationBanner(road, planning)?.text)
        assertEquals(emptyList<String>(), cardNotices(road, planning))

        assertEquals(listOf(NavigationCopy.REPLANNING), cardNotices(trip, moving(trip, "", legIndex = 1).copy(isRerouting = true)))
        val first = road.copy(legs = emptyList())
        assertEquals("the first route is no new one", emptyList<String>(), cardNotices(first, moving(first, "").copy(isRerouting = true)))
    }

    /** What guidance shows for this moment, and says aloud where it is news. */
    private fun whatIsSaid(plan: TourPlan, state: NavigationRuntimeState): String {
        val progress = requireNotNull(state.progress)
        if (plan.externalMap != null) return externalTripInstruction(plan, progress, targetDistanceMeters = null)
        val now = NavigationUpdate(
            progress, currentLocation = null, target = null, targetPointId = null,
            remainingDistanceMeters = 0.0, instruction = "", requestReroute = false,
        )
        return navigationSentence(plan, now).shown
    }

    private fun covered(plan: TourPlan, state: NavigationRuntimeState): String? =
        bannerInWords(requireNotNull(navigationBanner(plan, state)), plan, state)

    private fun words(plan: TourPlan, instruction: String, legIndex: Int = 0, state: NavigationState = NavigationState.NAVIGATING) =
        cardInstruction(plan, moving(plan, instruction, legIndex, state))

    private fun moving(
        plan: TourPlan,
        instruction: String,
        legIndex: Int = 0,
        state: NavigationState = NavigationState.NAVIGATING,
    ): NavigationRuntimeState =
        fixtures.running(plan, state, legIndex).copy(instruction = instruction, currentLocation = GeoPoint(1.0, 1.0))

    /** A walk to the station, the ride, and a walk to the place. */
    private fun tripWith(ride: TransitLegDetails): TourPlan =
        with(fixtures) { transitPlan(walk(), ride(ride), walk(to = a)) }
}
