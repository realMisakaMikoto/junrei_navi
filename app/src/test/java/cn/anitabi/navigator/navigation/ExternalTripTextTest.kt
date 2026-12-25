package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalTripTextTest {
    @Test
    fun `each state offers the one step that fits it`() {
        val steps = NavigationState.entries.associateWith { externalTripStep(progress(it)) }

        assertEquals(HandoffMode.OPEN, steps[NavigationState.NAVIGATING])
        assertEquals(HandoffMode.ARRIVE, steps[NavigationState.ARRIVING])
        assertEquals(HandoffMode.NEXT, steps[NavigationState.DWELLING])
        assertEquals(HandoffMode.NEXT, steps[NavigationState.NEXT_STOP])
        assertNull(steps[NavigationState.COMPLETED])
        assertNull(steps[NavigationState.ENDED])
        assertNull(externalTripStep(progress(NavigationState.NAVIGATING).copy(isPaused = true)))
        assertEquals(ExternalMapCopy.LEAVE_EARLY, externalTripStepLabel(plan(), progress(NavigationState.DWELLING)))
        assertEquals(ExternalMapCopy.NEXT_LEG, externalTripStepLabel(plan(), progress(NavigationState.NEXT_STOP)))
        val last = progress(NavigationState.DWELLING).copy(legIndex = plan().legs.lastIndex)
        assertEquals(CommonCopy.DONE, externalTripStepLabel(plan(), last))
    }

    /** The shade stays open after 暂停 and 继续, and closes after every other button. */
    @Test
    fun `whoever pauses a trip or goes on twice quickly never meets another button of the notification`() {
        NavigationState.entries.map(::progress).filter { externalTripStep(it) != null }.forEach { running ->
            val buttons = noticeButtons(running)
            val whilePaused = noticeButtons(running.copy(isPaused = true))

            assertEquals("${running.state}", buttons.indexOf(NoticeButton.PAUSE), whilePaused.indexOf(NoticeButton.RESUME))
            assertEquals("${running.state}", buttons.indexOf(NoticeButton.END), whilePaused.indexOf(NoticeButton.END))
            assertEquals("${running.state}", NoticeButton.STEP, buttons.last())
            assertEquals("a paused trip has no step", 2, whilePaused.size)
        }
        assertEquals(emptyList<NoticeButton>(), noticeButtons(progress(NavigationState.COMPLETED)))
    }

    @Test
    fun `the window names the stop, the leg and the distance`() {
        val text = overlayText(plan(), progress(NavigationState.NAVIGATING), targetDistanceMeters = 1_234.0)

        assertEquals("目标 · 一号", text.title)
        assertEquals("第 1/3 段 · 1.2 公里", text.summary)
        assertEquals("路线由 Google 地图规划", text.status)
        assertEquals("1/3", text.ball)
        assertEquals(ExternalMapCopy.OPEN_LEG, text.step)
    }

    @Test
    fun `whoever came near and is far away again is not told that they are almost there`() {
        val near = progress(NavigationState.ARRIVING)

        listOf(20.0, 300.0).forEach { distance ->
            val text = overlayText(plan(), near, distance)
            assertEquals("快到 一号 了，到达后请确认", externalTripInstruction(plan(), near, distance))
            assertEquals(ExternalMapCopy.STATUS_ARRIVING, text.status)
            assertEquals(ExternalMapCopy.BALL_ARRIVED, text.ball)
        }
        // In a train or a building no position comes in, and they may be anywhere.
        listOf(null, 380.0).forEach { distance ->
            val text = overlayText(plan(), near, distance)
            assertEquals("刚才到过 一号 附近，去过了请确认到达", externalTripInstruction(plan(), near, distance))
            assertEquals(ExternalMapCopy.STATUS_WAS_NEAR, text.status)
            assertEquals(ExternalMapCopy.BALL_CONFIRM, text.ball)
            assertEquals("they may well have been there", ExternalMapCopy.CONFIRM_ARRIVAL, text.step)
        }
        assertEquals(
            "one who never came near is still on the way",
            "前往 一号，路线由 Google 地图规划",
            externalTripInstruction(plan(), progress(NavigationState.NAVIGATING), targetDistanceMeters = 380.0),
        )
    }

    @Test
    fun `while staying only leaving early is possible`() {
        val text = overlayText(plan(), progress(NavigationState.DWELLING), targetDistanceMeters = null)

        assertEquals("第 1/3 段", text.summary)
        assertEquals(ExternalMapCopy.STAYING, text.status)
        assertEquals(ExternalMapCopy.LEAVE_EARLY, text.step)
    }

    @Test
    fun `at a place the window tells no distance and waits for no position`() {
        listOf(NavigationState.DWELLING, NavigationState.NEXT_STOP).forEach { atPlace ->
            assertEquals("第 1/3 段", overlayText(plan(), progress(atPlace), targetDistanceMeters = 20.0).summary)
            assertEquals("第 1/3 段", overlayText(plan(), progress(atPlace), targetDistanceMeters = null).summary)
        }
        assertEquals("第 1/3 段 · 等待定位", overlayText(plan(), progress(NavigationState.NAVIGATING), targetDistanceMeters = null).summary)
        assertEquals("第 1/3 段 · 等待定位", overlayText(plan(), progress(NavigationState.ARRIVING), targetDistanceMeters = null).summary)
    }

    @Test
    fun `without a stay the next leg follows the arrival and not the end of a stay`() {
        val next = progress(NavigationState.NEXT_STOP)
        val withoutStay = plan().copy(dwellMinutes = 0)

        assertEquals("已到 一号，可以开始下一段", externalTripInstruction(withoutStay, next, targetDistanceMeters = null))
        assertEquals(ExternalMapCopy.STATUS_REACHED, overlayText(withoutStay, next, targetDistanceMeters = 20.0).status)
        val withStay = plan().copy(dwellMinutes = 15)
        assertEquals(ExternalMapCopy.LEAVE_NOW, externalTripInstruction(withStay, next, targetDistanceMeters = null))
        assertEquals(ExternalMapCopy.STATUS_NEXT, overlayText(withStay, next, targetDistanceMeters = 20.0).status)
    }

    @Test
    fun `folded into the ball the window still says when the user is needed`() {
        val balls = NavigationState.entries.associateWith { overlayText(plan(), progress(it), targetDistanceMeters = 20.0).ball }

        assertEquals(ExternalMapCopy.BALL_ARRIVED, balls[NavigationState.ARRIVING])
        assertEquals("1/3", balls[NavigationState.DWELLING])
        assertEquals(ExternalMapCopy.BALL_LEAVE, balls[NavigationState.NEXT_STOP])
    }

    @Test
    fun `the way back is named after where the trip started`() {
        val back = progress(NavigationState.NAVIGATING).copy(legIndex = 2)

        assertEquals("前往 出发时的位置，路线由 Google 地图规划", externalTripInstruction(plan(), back, targetDistanceMeters = null))
        assertEquals(ExternalMapCopy.PAUSED, externalTripInstruction(plan(), back.copy(isPaused = true), targetDistanceMeters = null))
    }

    @Test
    fun `the name of the work makes room for the stop`() {
        val named = plan().let { plan ->
            plan.copy(selectedPoints = plan.selectedPoints.map { it.copy(name = "《作品》· ${it.name}") })
        }

        assertEquals("一号", externalTripTarget(named, progress(NavigationState.NAVIGATING)))
        val odd = named.copy(selectedPoints = named.selectedPoints.map { it.copy(name = "《看板》前") })
        assertEquals("《看板》前", externalTripTarget(odd, progress(NavigationState.NAVIGATING)))
    }

    private fun progress(state: NavigationState) = NavigationProgress("tour", state = state)

    private fun plan(): TourPlan {
        val points = listOf("一号", "二号").mapIndexed { index, name ->
            PilgrimagePoint("point-$index", name, GeoPoint(35.0 + index, 139.0))
        }
        return TourPlan(
            id = "tour",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = points,
            orderedPoints = points,
            legs = emptyList(),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.RETURN_TO_START,
            estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
            initialStart = GeoPoint(34.9, 139.0),
        ).forExternalMap(ExternalMapApp.GOOGLE_MAPS)
    }
}
