package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.navigation.*
import org.junit.Assert.*
import org.junit.Test

/** Exercise the progress, display, speech and vibration path as a single consumer would. */
class TripFeedbackTest {
    private fun point(meters: Int) = GeoPoint(35.0 + meters / 111195.0, 139.0)
    private val info = TransitLegDetails("SUBWAY", "地铁8号线", departureStop = "西藏北路", arrivalStop = "人民广场",
        stopCount = 3, intermediateStops = listOf(RideStop("中兴路", coordinate = point(300)), RideStop("曲阜路", coordinate = point(1000))))
    private val train = rideLeg(info).copy(from = point(0), to = point(1800), geometry = listOf(point(0), point(1800)), distanceMeters = 1800.0)
    private val base = testTrip(TravelMode.TRANSIT, rideLeg(info), walkLeg("出口", to = "test")).copy(
        legs = listOf(train, walkLeg("出口", to = "test")))
    private val speech = Speaker()
    private val pulses = mutableListOf<Pulse>()
    private val voice = NavigationVoice(speech, clock = { 100L }, vibrate = { pulses += it }) { true }

    private class Speaker : Speech {
        val words = mutableListOf<String>()
        val queued = mutableListOf<() -> Unit>()
        override val isReady = true
        override val isSpeaking = false
        override fun stop() = queued.clear()
        override fun close() = stop()
        override fun say(text: String, id: String, afterwards: Boolean) = error("Speech missing its vibration")
        override fun sayWithCue(text: String, id: String, afterwards: Boolean, onStart: () -> Unit) {
            words.add(text)
            queued += onStart
        }
        fun start() = queued.removeAt(0).invoke()
    }

    @Test fun coldVoiceKeepsOnlyTheCurrentCueAndCannotReplayItAfterTimeoutOrStop() {
        val startup = SpeechStartup()
        val said = mutableListOf<String>()
        val engine = object : Speech {
            override val isReady = false
            override val isStarting get() = startup.starting
            override val isSpeaking get() = startup.hasPrompt
            override fun say(text: String, id: String, afterwards: Boolean) = error("Expected a paired prompt")
            override fun sayWithCue(text: String, id: String, afterwards: Boolean, onStart: () -> Unit) {
                startup.hold { ready ->
                    if (ready) said.add(text)
                    onStart()
                }
            }
            override fun stop() = startup.cancel()
            override fun close() = stop()
        }
        val cold = NavigationVoice(engine, clock = { 0L }, vibrate = { pulses += it }) { true }
        cold.speak("前方左转", "ahead")
        cold.cancelQueued()
        assertFalse(startup.hasPrompt)
        cold.speak("前方右转", "new-ahead")
        cold.speak("现在右转", "new-now", pulse = Pulse.TURN)
        assertTrue(pulses.isEmpty())
        startup.finish(true)
        assertEquals(listOf("现在右转"), said)
        assertEquals(listOf(Pulse.TURN), pulses)
        val slow = SpeechStartup()
        slow.hold { ready -> if (ready) said += "过期" else pulses += Pulse.TWO_STOPS }
        slow.finish(false)
        slow.finish(true)
        assertEquals(1, said.size)
        assertEquals(listOf(Pulse.TURN, Pulse.TWO_STOPS), pulses)
    }

    @Test fun manualBoardingStopsWaitingEvenWhenAnInaccurateFixReturnsToTheEntrance() {
        val engine = NavigationEngine(base, NavigationProgress(base.id, state = NavigationState.NAVIGATING))
        val feedback = TripFeedback(RideTracker())
        val initial = engine.onLocation(point(0), 1_000, 8.0)
        val ride = requireNotNull(feedback.read(base, initial, 1_000).ride)
        assertFalse(ride.position.onBoard)
        assertFalse(feedback.confirm("earlier-ride", 0))
        assertTrue(feedback.confirm(ride.key, 0))
        engine.confirmCurrentRide(1_500)
        val update = engine.onTick(1_500, holdsTimetable = true)
        assertEquals(Boarding.ABOARD, update.boarding)
        assertTrue(feedback.read(base, update, 1_500).ride!!.position.onBoard)
        assertEquals(Boarding.ABOARD, engine.onLocation(point(0), 2_000, 20.0).boarding)
        assertEquals(Boarding.ABOARD, engine.onLocation(point(1), 3_000, 5.0).boarding)
    }

    @Test fun oneUtteranceAndPulseAtEachCallDespiteNoiseReopeningAndLiveUpdates() {
        var saved: RideCheckpoint? = null
        fun tracker() = TripFeedback(RideTracker({ saved }, { saved = it }))
        var feedback = tracker()
        fun at(meters: Int, t: Long, trip: TourPlan = base) {
            val fix = base.updateAt(0, NavigationState.NAVIGATING).copy(
                currentLocation = point(meters), currentLocationAccuracyMeters = 6.0,
                routePosition = train.routeLine().locate(point(meters)), boarding = Boarding.ABOARD)
            val prompt = feedback.read(trip, fix, t)
            prompt.deliver(voice, trip, fix)
        }
        at(180, 1_500)
        at(300, 5_000)
        assertEquals(listOf("还有两站到人民广场"), speech.words)
        assertTrue(pulses.isEmpty())
        speech.start()
        at(297, 6_000)
        feedback = tracker()
        at(300, 7_000)
        at(950, 39_000)
        val fresh = base.copy(legs = listOf(train.copy(transit = info.copy(realtime = true)), base.legs.last()))
        at(1000, 40_000, fresh)
        at(1010, 41_000, fresh)
        assertEquals("下一站是人民广场，请准备下车", speech.words.last())
        assertEquals(listOf(Pulse.TWO_STOPS), pulses)
        speech.start()
        assertEquals(listOf(Pulse.TWO_STOPS, Pulse.NEXT_STOP), pulses)
        assertEquals(2, speech.words.size)
        assertTrue(speech.queued.isEmpty())
        voice.replay("test")
        speech.start()
        assertEquals(Pulse.NEXT_STOP, pulses.last())
        assertEquals(3, pulses.size)
    }

    @Test fun closeTurnsCombineOnlyTheAdvanceWarningAndNeverReplayACompletedTurn() {
        val foot = train.copy(mode = TravelMode.WALK, transit = null, steps = listOf(
            RouteStep("直行", 100.0, 80.0, point(0), TurnKind.STRAIGHT),
            RouteStep("左转", 25.0, 20.0, point(100), TurnKind.LEFT),
            RouteStep("右转", 1675.0, 800.0, point(125), TurnKind.RIGHT),
        ))
        val trip = base.copy(legs = listOf(foot, train))
        val feedback = TripFeedback(RideTracker())
        fun at(meters: Int) {
            val stage = when {
                meters >= 125 -> 2
                meters >= 100 -> 1
                else -> 0
            }
            val fix = trip.updateAt(0, NavigationState.NAVIGATING, stepIndex = stage).copy(
                currentLocation = point(meters), currentLocationAccuracyMeters = 3.0,
                routePosition = foot.routeLine().locate(point(meters)),
            )
            feedback.read(trip, fix, 1000L * meters).deliver(voice, trip, fix)
            if (speech.queued.isNotEmpty()) speech.start()
        }
        listOf(1, 52, 57, 90, 96, 100, 101, 109, 120, 123, 125, 131, 142).forEach(::at)
        assertEquals(listOf("前方50 米左转，随后右转", "现在左转", "现在右转"), speech.words)
        assertEquals(listOf(Pulse.SHORT, Pulse.TURN, Pulse.TURN), pulses)
    }

    @Test fun aReplannedOrStoppedTripDoesNotBuzzForQueuedSpeech() {
        voice.speak("前方左转", "old-turn")
        voice.cancelQueued()
        assertTrue(pulses.isEmpty())
        assertTrue(speech.queued.isEmpty())
        voice.speak("前方右转", "new-turn")
        speech.start()
        assertEquals(listOf(Pulse.SHORT), pulses)
    }
}
