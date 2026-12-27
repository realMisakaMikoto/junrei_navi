package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NEAR_TURN_MARK
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NavigationVoiceTest {
    private val speech = RecordedSpeech()
    private var isOn = true
    private var now = 0L
    private val voice = NavigationVoice(speech, clock = { now }) { isOn }

    @Test
    fun `what comes right after news waits until the news is heard`() {
        voice.speak("已到 神社", "arriving", isNews = true)
        now += 1_000
        voice.speak("前往 咖啡店", "leaving", isNews = true)
        now += 1_000
        voice.speak("120 米后，右转", "turn")

        assertEquals(listOf("已到 神社", "+前往 咖啡店", "+120 米后，右转"), speech.said)
    }

    @Test
    fun `news of a train do not make the voice repeat the way`() {
        voice.speak("步行到 南站", "walk")
        now += 60_000
        voice.tell("合成线 晚点 5 分")
        voice.speak("步行到 南站", "walk")
        isOn = false
        voice.tell("合成线停运")

        assertEquals(listOf("步行到 南站", "+合成线 晚点 5 分"), speech.said)
    }

    @Test
    fun `a direction gives way to a newer one and to news`() {
        voice.speak("120 米后，右转", "turn")
        now += 1_000
        voice.speak("40 米后，右转", "turn:near")
        now += 1_000
        voice.speak("已到 神社", "arriving", isNews = true)

        assertEquals(listOf("120 米后，右转", "40 米后，右转", "已到 神社"), speech.said)
    }

    @Test
    fun `a turn that has just come close is told again only in other words`() {
        voice.speak("沿路步行 55 米左转", "turn 1")
        now += 5_000
        voice.speak("沿路步行 55 米左转", "turn 1$NEAR_TURN_MARK")
        voice.speak("沿路步行 55 米左转", "turn 2")
        now += 5_000
        voice.speak("50 米后，左转", "turn 2$NEAR_TURN_MARK")

        assertEquals(listOf("沿路步行 55 米左转", "沿路步行 55 米左转", "50 米后，左转"), speech.said)
    }

    @Test
    fun `where the words never change they are heard again close by`() {
        voice.speak("通过人行横道", "step 1")
        now += 120_000
        voice.speak("通过人行横道", "step 1$NEAR_TURN_MARK")

        assertEquals(listOf("通过人行横道", "通过人行横道"), speech.said)
    }

    @Test
    fun `news of a while ago holds nothing up`() {
        voice.speak("前往 咖啡店", "leaving", isNews = true)
        now += 1_000
        voice.speak("120 米后，右转", "turn")
        now += 4_500
        voice.speak("40 米后，右转", "turn:near")
        speech.isSpeaking = false
        now += 60_000
        voice.speak("已到 咖啡店", "arriving", isNews = true)

        assertEquals(listOf("前往 咖啡店", "+120 米后，右转", "40 米后，右转", "已到 咖啡店"), speech.said)
    }

    @Test
    fun `switched off the voice falls silent at once, and switched on again it says what is ahead`() {
        voice.speak("已到 神社", "arriving", isNews = true)
        isOn = false
        voice.speak(null, "staying")
        assertFalse(speech.isSpeaking)
        voice.speak("前往 咖啡店", "leaving", isNews = true)
        isOn = true
        voice.speak("前往 咖啡店", "leaving", isNews = true)

        assertEquals(listOf("已到 神社", "前往 咖啡店"), speech.said)
    }

    @Test
    fun `what could not be said yet is said once the phone is ready`() {
        speech.isReady = false
        voice.speak("120 米后，右转", "turn")
        speech.isReady = true
        voice.speak("110 米后，右转", "turn")
        voice.speak("100 米后，右转", "turn")

        assertEquals(listOf("110 米后，右转"), speech.said)
    }

    @Test
    fun `another road is told from its first turn, although it counts its turns the same way`() {
        voice.speak("350 米后，右转", "NAVIGATING:0:0")
        voice.startOver()
        voice.speak("350 米后，右转", "NAVIGATING:0:0")

        assertEquals(2, speech.said.size)
    }

    @Test
    fun `a new timetable that begins with the same ride is not read out again`() {
        voice.speak("乘坐 1号线", "NAVIGATING:0:0")
        voice.takeNewPlan()
        voice.speak("乘坐 1号线", "NAVIGATING:0:0")
        voice.takeNewPlan()
        voice.speak("乘坐 2号线", "NAVIGATING:0:0")
        voice.speak("准备下车", "ARRIVING:0:0", isNews = true)

        assertEquals(listOf("乘坐 1号线", "乘坐 2号线", "准备下车"), speech.said)
    }

    @Test
    fun `the last sentence is heard to its end before the voice is put away`() = runTest {
        val clocked = clockedVoice()
        clocked.speak("全部地点都到了", "completed", isNews = true)
        val waiting = async { clocked.letFinish() }
        advanceTimeBy(3_500)
        assertFalse(waiting.isCompleted)
        speech.isSpeaking = false
        advanceTimeBy(300)
        assertTrue(waiting.isCompleted)
    }

    @Test
    fun `where nothing was said nothing is waited for`() = runTest {
        isOn = false
        val clocked = clockedVoice()
        clocked.speak("全部地点都到了", "completed", isNews = true)
        clocked.letFinish()

        assertEquals(0L, currentTime)
    }

    @Test
    fun `a phone that never stops speaking does not keep the trip open`() = runTest {
        val clocked = clockedVoice()
        clocked.speak("全部地点都到了", "completed", isNews = true)
        clocked.letFinish()

        assertTrue(speech.isSpeaking)
        assertTrue("$currentTime ms", currentTime in 8_000L..8_500L)
    }

    @Test
    fun `on a walk to two places everything that matters is heard once`() {
        val trip = testTrip(
            TravelMode.WALK,
            walkLeg("向北走", "右转", to = "神社"),
            walkLeg("向北走", "左转", to = "咖啡店"),
        )
        val engine = NavigationEngine(trip)
        fun hear(update: NavigationUpdate) = hear(trip, update)

        hear(engine.start())
        assertEquals("without a position nobody knows how far the turn is", emptyList<String>(), speech.said)
        hear(engine.onLocation(GeoPoint(35.0, 139.0), nextSecond()))
        hear(engine.onLocation(GeoPoint(35.0001, 139.0), nextSecond()))
        hear(engine.onLocation(GeoPoint(35.0007, 139.0), nextSecond()))
        hear(engine.onLocation(GeoPoint(35.001, 139.0), nextSecond()))
        hear(engine.onLocation(GeoPoint(35.002, 139.0), nextSecond()))
        hear(engine.onTick(nextSecond()))
        hear(engine.leaveStop())
        hear(engine.onTick(nextSecond()))
        hear(engine.onLocation(GeoPoint(35.004, 139.0), nextSecond()))
        hear(engine.onTick(nextSecond()))
        hear(engine.leaveStop())

        assertEquals(
            listOf(
                "110 米后，右转", "30 米后，右转", "右转", "已到 神社",
                "+前往 咖啡店", "+110 米后，左转", "+已到 咖啡店", "+全部地点都到了",
            ),
            speech.said,
        )
    }

    @Test
    fun `after leaving the road the new one is told from its first turn`() {
        val old = testTrip(TravelMode.WALK, walkLeg("向北走", "右转", to = "神社"))
        val onOldRoad = NavigationEngine(old)
        onOldRoad.start()
        hear(old, onOldRoad.onLocation(GeoPoint(35.0, 139.0), nextSecond()))

        val new = testTrip(TravelMode.WALK, walkLeg("向北走", "左转", to = "神社"))
        val onNewRoad = NavigationEngine(new, NavigationProgress(new.id, state = NavigationState.NAVIGATING))
        voice.startOver()
        hear(new, onNewRoad.onTick(nextSecond()))
        hear(new, onNewRoad.onLocation(GeoPoint(35.0, 139.0), nextSecond()))

        assertEquals(listOf("110 米后，右转", "110 米后，左转"), speech.said)
    }

    private fun hear(trip: TourPlan, update: NavigationUpdate) {
        val sentence = navigationSentence(trip, update)
        voice.speak(sentence.spoken, update.announcementKey, sentence.isNews)
    }

    private fun nextSecond(): Long {
        now += 1_000
        return now
    }

    private fun TestScope.clockedVoice() = NavigationVoice(speech, clock = { currentTime }) { isOn }

    /** Speaks until it is told otherwise. A sentence that waited for the one before it begins with a plus. */
    private class RecordedSpeech : Speech {
        val said = mutableListOf<String>()
        override var isReady = true
        override var isSpeaking = false

        override fun say(text: String, id: String, afterwards: Boolean) {
            said += if (afterwards) "+$text" else text
            isSpeaking = true
        }

        override fun stop() {
            isSpeaking = false
        }

        override fun close() = stop()
    }
}
