package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.DirectionWatch
import cn.anitabi.navigator.core.navigation.RideCheckpoint
import cn.anitabi.navigator.core.navigation.RideTracker
import cn.anitabi.navigator.core.navigation.routeLine
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ActiveJourneyTest {
    private fun p(meters: Int) = GeoPoint(35 + meters / 111195.0, 139.0)
    private val line = ride("8 号线", "沈杜公路", "西藏北路", "人民广场").copy(
        stopCount = 3,
        intermediateStops = listOf(RideStop("中兴路", coordinate = p(300)), RideStop("曲阜路", coordinate = p(1700))),
    )
    private val leg = rideLeg(line).copy(from = p(0), to = p(2000), geometry = listOf(p(0), p(2000)), distanceMeters = 2000.0)
    private val plan = testTrip(TravelMode.TRANSIT).copy(legs = listOf(leg))
    private fun fix(meters: Int, boarded: Boolean = true) = plan.updateAt(0, NavigationState.NAVIGATING).copy(
        currentLocation = p(meters),
        currentLocationAccuracyMeters = 5.0,
        routePosition = leg.routeLine().locate(p(meters)),
        boarding = if (boarded) Boarding.ABOARD else Boarding.UNKNOWN,
    )

    @Test fun unequalStopSpacingAndRestart() {
        var saved: RideCheckpoint? = null
        fun tracker() = RideTracker({ saved }, { saved = it })
        val t = tracker()
        assertFalse(t.update(plan, fix(0, false), 0)!!.position.onBoard)
        assertEquals(3, t.update(plan, fix(130), 500)!!.position.remaining)
        val two = t.update(plan, fix(300), 5_000)!!
        assertEquals(2, two.alert)
        assertEquals(0f, two.position.fraction)
        val mid = t.update(plan, fix(1000), 75_000)!!
        assertEquals(0.50, mid.position.fraction.toDouble(), .01)
        assertEquals("中兴路", mid.position.lastName)
        assertEquals("曲阜路", mid.position.nextName)
        assertNull(mid.alert)
        val fresh = tracker()
        assertNull(fresh.update(plan, fix(302), 78_000)!!.alert)
        assertEquals(1, fresh.update(plan, fix(1700), 198_000)!!.alert)
        assertEquals(2, fresh.update(plan, fix(300), 199_000)!!.position.stop)
        assertNull(fresh.update(plan, fix(1720), 201_000)!!.alert)
        val terminal = fresh.update(plan, fix(1995), 230_000)!!
        assertEquals(3, terminal.position.stop)
        assertEquals(0f, terminal.position.fraction)
        assertEquals(0, terminal.position.remaining)
        assertNull(terminal.alert)
        assertTrue("已过中兴路，下一站曲阜路" in mid.position.spokenPosition)
    }

    @Test fun noLateWarningAndNoEqualDistanceGuess() {
        val t = RideTracker()
        assertEquals(1, t.update(plan, fix(1840), 3000)!!.alert)
        assertNull(t.update(plan, fix(500), 4000)!!.alert)
        val noStops = plan.copy(legs = listOf(leg.copy(transit = line.copy(intermediateStops = emptyList()))))
        val unknown = RideTracker()
        val first = unknown.update(noStops, fix(1700), 3000)!!
        assertNull(first.alert)
        assertTrue(first.position.locating)
        assertNull(first.position.remaining)
        val stale = unknown.update(noStops, fix(1800).copy(isLocationLost = true), 40_000)!!
        assertTrue(stale.position.locating)
        assertNull(stale.position.remaining)
        unknown.confirm(first.key, 2)
        assertEquals(1, unknown.update(noStops, fix(1810), 41_000)!!.alert)
        assertNull(unknown.update(noStops, fix(1810), 42_000)!!.alert)
    }

    @Test fun scheduleOnlyAfterBoardingAndOnlyOnThisRide() {
        val time = Instant.parse("2026-06-25T05:00:00Z")
        val scheduled = line.copy(
            departureTime = time.toString(), arrivalTime = time.plusSeconds(360).toString(),
            intermediateStops = listOf(RideStop("A", time.plusSeconds(90).toString()), RideStop("B", time.plusSeconds(270).toString())),
        )
        val trip = plan.copy(legs = listOf(leg.copy(transit = scheduled)))
        val update = trip.updateAt(0, NavigationState.NAVIGATING).copy(isLocationLost = true)
        val t = RideTracker()
        val now = time.plusSeconds(150).toEpochMilli()
        assertFalse(t.update(trip, update, now)!!.position.onBoard)
        val boarded = update.copy(boarding = Boarding.ABOARD)
        val estimated = t.update(trip, boarded, now)!!
        assertTrue(estimated.position.estimated)
        assertEquals(2, estimated.alert)
        assertEquals(1, t.update(trip, boarded, now + 140_000)!!.alert)
        assertTrue(t.update(trip, boarded.copy(hasOldTimes = true), now + 141_000)!!.position.locating)
        assertNull(t.update(trip, boarded.copy(progress = boarded.progress.copy(isPaused = true)), now))
    }

    @Test fun shortRideWaitingAndTransfer() {
        val short = leg.copy(transit = line.copy(stopCount = 1, intermediateStops = emptyList()))
        val trip = plan.copy(legs = listOf(short, walkLeg("换乘"), short))
        val t = RideTracker()
        val wait = t.update(trip, fix(0, false), 0)!!
        assertNull(wait.alert)
        t.confirm(wait.key, 0)
        assertEquals(1, t.update(trip, fix(5, false), 1000)!!.alert)
        assertNull(t.update(trip, fix(100), 4000)!!.alert)
        assertNull(t.update(trip, trip.updateAt(1, NavigationState.NAVIGATING), 9000))
        assertEquals(1, t.update(trip, trip.updateAt(2, NavigationState.NAVIGATING).copy(boarding = Boarding.ABOARD), 19000)!!.alert)
    }

    @Test fun transitWalkWithTwoRightTurnsHasIndependentPrompts() {
        val points = listOf(p(0), p(100), GeoPoint(p(100).latitude, 139.001), GeoPoint(35.0, 139.001))
        val foot = walkLeg("步行").copy(geometry = points, from = points.first(), to = points.last())
        val trip = plan.copy(legs = listOf(foot, leg))
        val watch = DirectionWatch()
        fun at(point: GeoPoint) = watch.update(trip, fix(0, false).copy(
            currentLocation = point, routePosition = foot.routeLine().locate(point),
        ))?.cue
        assertNull(at(p(30)))
        assertEquals(false, at(p(60))!!.immediate)
        assertNull(at(p(72)))
        assertEquals("现在右转", at(p(96))!!.spoken)
        assertNull(at(points[1]))
        assertEquals(false, at(GeoPoint(points[1].latitude, 139.00065))!!.immediate)
        assertEquals("现在右转", at(points[2])!!.spoken)
        assertNull(at(points[2]))
    }

    @Test fun cuesUseRealStepAndDoNotRepeatOnJitter() {
        val way = leg.copy(mode = TravelMode.WALK, transit = null, steps = listOf(
            RouteStep("向北", 100.0, 100.0, p(0)), RouteStep("左转", 1900.0, 600.0, p(100), TurnKind.LEFT),
        ))
        val trip = plan.copy(mode = TravelMode.WALK, legs = listOf(way))
        val watch = DirectionWatch()
        fun cue(m: Int) = watch.update(trip, fix(m, false))?.cue
        assertNull(cue(0))
        assertEquals(false, cue(53)?.immediate)
        assertNull(cue(49))
        assertNull(cue(65))
        assertEquals("现在左转", cue(96)?.spoken)
        assertNull(cue(94))
    }

    @Test fun mutedSpeechStillVibratesAndUnmutingDoesNotDoubleBuzz() {
        var on = false
        val pulses = mutableListOf<Pulse>()
        val words = mutableListOf<String>()
        val speech = object : Speech {
            override val isReady = true
            override val isSpeaking = false
            override fun stop() = Unit
            override fun close() = Unit
            override fun say(text: String, id: String, afterwards: Boolean) { words += text }
        }
        val voice = NavigationVoice(speech, clock = { 10L }, vibrate = { pulses.add(it) }) { on }
        voice.speak("前方左转", "turn:ahead")
        voice.speak("前方左转", "turn:ahead")
        assertTrue(words.isEmpty())
        on = true
        voice.speak("前方左转", "turn:ahead")
        voice.speak("现在左转", "turn:now", pulse = Pulse.TURN)
        voice.tell("还有两站", Pulse.TWO_STOPS)
        voice.tell("下一站下车", Pulse.NEXT_STOP)
        voice.replay("")
        assertEquals(listOf(Pulse.SHORT, Pulse.TURN, Pulse.TWO_STOPS, Pulse.NEXT_STOP, Pulse.NEXT_STOP), pulses)
        assertEquals(5, words.size)
    }
}
