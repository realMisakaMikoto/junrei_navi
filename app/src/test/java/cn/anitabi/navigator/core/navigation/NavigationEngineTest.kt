package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.abs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationEngineTest {
    @Test
    fun `route refresh resumes the first remaining leg after next-stop state`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val recovered = NavigationProgress(
            tourId = plan.id,
            legIndex = 8,
            stepIndex = 3,
            state = NavigationState.NEXT_STOP,
            offRouteSinceEpochMillis = 1L,
        ).afterRouteRefresh(hasRemainingLegs = true)
        val engine = NavigationEngine(plan, recovered)

        assertEquals(-1, recovered.legIndex)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(2L).progress.state)
        assertEquals(0, engine.progress.legIndex)
    }

    @Test
    fun `route refresh completes when no remaining leg exists`() {
        val recovered = NavigationProgress(
            tourId = "tour",
            state = NavigationState.NAVIGATING,
        ).afterRouteRefresh(hasRemainingLegs = false)

        assertEquals(NavigationState.COMPLETED, recovered.state)
        assertEquals(0, recovered.legIndex)
    }

    @Test
    fun `a trip stopped during a stay goes on to the next place, not back to the one reached`() {
        val plan = planWithTwoStops(dwellMinutes = 15)
        // "结束" while staying at a keeps the leg to a and the place as reached, and saves the trip as planned.
        val stopped = NavigationProgress(plan.id, legIndex = 0, stepIndex = 2, completedPointIds = setOf("a"))
        val engine = NavigationEngine(plan, stopped)

        assertEquals(NavigationState.NAVIGATING, engine.start().progress.state)
        assertEquals(1, engine.progress.legIndex)
        assertEquals(0, engine.progress.stepIndex)
        // Still standing at a does not start a second stay there.
        assertEquals(NavigationState.NAVIGATING, engine.onLocation(plan.legs[0].to, 1_000L).progress.state)
    }

    @Test
    fun `a trip reopened during a stay, stopped and continued still has its places ahead`() {
        val plan = planWithTwoStops(dwellMinutes = 15)
        // Opened again after the app was closed at a place: the rest of the trip was planned from there.
        val reopened = NavigationProgress(
            tourId = plan.id,
            legIndex = 3,
            state = NavigationState.DWELLING,
            completedPointIds = setOf("reached before"),
            dwellingUntilEpochMillis = 900_000L,
        ).afterRouteRefresh(hasRemainingLegs = true)
        val stopped = plan.stoppedAt(reopened)
        assertEquals(-1, stopped.legIndex)
        assertEquals(NavigationState.PLANNED, stopped.state)
        val engine = NavigationEngine(plan, stopped)

        assertEquals(NavigationState.NAVIGATING, engine.start().progress.state)
        assertEquals(0, engine.progress.legIndex)
        assertEquals("a", engine.onTick(1_000L).targetPointId)
    }

    @Test
    fun `a trip stopped at its last place is complete when continued`() {
        val plan = planWithTwoStops(dwellMinutes = 15)
        val stopped = NavigationProgress(plan.id, legIndex = 1, completedPointIds = setOf("a", "b"))

        assertEquals(NavigationState.COMPLETED, NavigationEngine(plan, stopped).start().progress.state)
    }

    @Test
    fun `a trip stopped on the way keeps its leg and step`() {
        val plan = planWithTwoStops(dwellMinutes = 15)
        val stopped = NavigationProgress(plan.id, legIndex = 1, stepIndex = 2, completedPointIds = setOf("a"))
        val engine = NavigationEngine(plan, stopped)

        engine.start()
        assertEquals(1, engine.progress.legIndex)
        assertEquals(2, engine.progress.stepIndex)
    }

    @Test
    fun `arrival dwell next stop and completion follow the documented state sequence`() {
        val plan = planWithTwoStops(dwellMinutes = 1)
        val engine = NavigationEngine(plan)

        assertEquals(NavigationState.NAVIGATING, engine.start().progress.state)
        assertEquals(
            NavigationState.ARRIVING,
            engine.onLocation(plan.legs[0].to, nowEpochMillis = 1_000L).progress.state,
        )
        assertEquals(NavigationState.DWELLING, engine.onTick(1_000L).progress.state)
        assertEquals(setOf("a"), engine.progress.completedPointIds)
        assertEquals(NavigationState.DWELLING, engine.onTick(60_999L).progress.state)
        assertEquals(NavigationState.NEXT_STOP, engine.onTick(61_000L).progress.state)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(61_001L).progress.state)
        assertEquals(1, engine.progress.legIndex)
        engine.onLocation(plan.legs[1].to, 62_000L)
        engine.onTick(62_000L)
        assertEquals(NavigationState.DWELLING, engine.onTick(121_999L).progress.state)
        val over = engine.onTick(122_000L).progress
        assertEquals("nothing sends the user to the place again", NavigationState.COMPLETED, over.state)
        assertEquals(1, over.legIndex)
        assertNull(over.dwellingUntilEpochMillis)
        assertEquals(over, engine.onTick(123_000L).progress)
    }

    @Test
    fun `off route must persist 15 seconds and reroutes are at least 60 seconds apart`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val engine = NavigationEngine(plan)
        val farFromRoute = GeoPoint(0.002, 0.0005)
        engine.start()

        assertFalse(engine.onLocation(farFromRoute, 0L).requestReroute)
        assertFalse(engine.onLocation(farFromRoute, 14_999L).requestReroute)
        assertTrue(engine.onLocation(farFromRoute, 15_000L).requestReroute)
        assertFalse(engine.onLocation(farFromRoute, 74_999L).requestReroute)
        assertTrue(engine.onLocation(farFromRoute, 75_000L).requestReroute)
    }

    @Test
    fun `return leg without pilgrimage destination skips dwell and still completes`() {
        val start = GeoPoint(0.0, 0.0)
        val stop = point("a", 0.001)
        val outbound = leg(start, stop.coordinate, "a")
        val returning = leg(stop.coordinate, start, destinationPointId = null)
        val engine = NavigationEngine(plan(listOf(stop), listOf(outbound, returning), dwellMinutes = 0))
        engine.start()
        engine.onLocation(stop.coordinate, 1L)
        engine.onTick(1L)
        engine.onTick(1L)
        engine.onTick(2L)
        engine.onLocation(start, 3L)
        assertEquals(NavigationState.ARRIVING, engine.progress.state)
        assertEquals("back where it began there is nowhere to go on to", NavigationState.COMPLETED, engine.onTick(3L).progress.state)
        assertEquals(setOf("a"), engine.progress.completedPointIds)
    }

    /** Saved by an earlier release in the second in which it told the user to go on, a trip is over all the same. */
    @Test
    fun `a trip taken up behind its last leg is complete`() {
        val plan = planWithTwoStops(dwellMinutes = 1)
        val engine = NavigationEngine(plan, NavigationProgress(plan.id, legIndex = 1, state = NavigationState.NEXT_STOP, completedPointIds = setOf("a", "b")))

        assertEquals(NavigationState.COMPLETED, engine.onTick(1L).progress.state)
    }

    @Test
    fun `transit leg advances by scheduled time when GPS is unavailable`() {
        val arrival = OffsetDateTime.parse("2026-07-29T09:10:00+09:00")
        val stop = point("a", 0.001)
        val transitLeg = leg(GeoPoint(0.0, 0.0), stop.coordinate, "a").copy(
            mode = TravelMode.TRANSIT,
            transit = TransitLegDetails(
                vehicleMode = "TRAIN",
                arrivalTime = arrival.toString(),
            ),
        )
        val engine = NavigationEngine(plan(listOf(stop), listOf(transitLeg), dwellMinutes = 0))
        engine.start()

        assertEquals(
            NavigationState.ARRIVING,
            engine.onTick(arrival.toInstant().toEpochMilli()).progress.state,
        )
    }

    @Test
    fun `a ride without a timetable ends near its station, where GPS returns outside the exit`() {
        val station = GeoPoint(0.001, 0.0)
        val nearStation = GeoPoint(0.002, 0.0) // about 111 m past it
        val place = point("a", 0.005)
        val ride = leg(GeoPoint(-0.05, 0.0), station, null)
            .copy(mode = TravelMode.TRANSIT, transit = TransitLegDetails(vehicleMode = "SUBWAY"))
        fun stateNearStation(first: TourLeg): NavigationState {
            val engine = NavigationEngine(plan(listOf(place), listOf(first, leg(station, place.coordinate, "a")), 0))
            engine.start()
            return engine.onLocation(nearStation, 1L).progress.state
        }

        assertEquals(NavigationState.ARRIVING, stateNearStation(ride))
        // A timetable ends the ride by itself, and a chosen place is only reached up close.
        val timed = TransitLegDetails(vehicleMode = "SUBWAY", arrivalTime = "2026-07-29T09:10:00+09:00")
        assertEquals(NavigationState.NAVIGATING, stateNearStation(ride.copy(transit = timed)))
        assertEquals(NavigationState.NAVIGATING, stateNearStation(ride.copy(destinationPointId = "a")))
        assertEquals(NavigationState.NAVIGATING, stateNearStation(leg(GeoPoint(-0.05, 0.0), station, null)))
    }

    @Test
    fun `with old times a ride ends near its station, and no clock moves the trip on`() {
        val trip = tripWithChange(timed = true)
        fun riding(hasOldTimes: Boolean) =
            NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING), hasOldTimes)
        val nearStation = GeoPoint(0.0509, 0.0) // about 100 m past it, as outside the exit
        val longAfter = SECOND_DEPARTURE + 7_200_000L

        val held = riding(hasOldTimes = true)
        assertEquals("the train of the plan has left without the user", NavigationState.NAVIGATING, held.onTick(longAfter).progress.state)
        assertEquals(NavigationState.ARRIVING, held.onLocation(nearStation, longAfter + 1_000L, accuracyMeters = 100.0).progress.state)
        held.onTick(longAfter + 2_000L)
        assertEquals("on foot to the next train", 1, held.onTick(longAfter + 3_000L).progress.legIndex)
        assertEquals("at the station of that one, which is gone as well", NavigationState.ARRIVING, held.onTick(longAfter + 4_000L).progress.state)

        val onTime = riding(hasOldTimes = false)
        val early = SECOND_DEPARTURE - 600_000L
        assertEquals("the timetable ends it", NavigationState.NAVIGATING, onTime.onLocation(nearStation, early, accuracyMeters = 100.0).progress.state)
        assertEquals(NavigationState.ARRIVING, onTime.onTick(SECOND_DEPARTURE - 300_000L).progress.state)
    }

    @Test
    fun `when no other ride is found for a missed one, nobody still at the station is told to get off`() {
        val withAWalkAtTheEnd = tripWithChange(timed = true)
        val straightToThePlace = withAWalkAtTheEnd.let { trip ->
            val place = point("b", 0.1)
            trip.copy(selectedPoints = listOf(place), orderedPoints = listOf(place), legs = trip.legs.take(2) + trip.legs[2].copy(destinationPointId = place.id))
        }
        listOf(withAWalkAtTheEnd, straightToThePlace).forEach { trip ->
            val late = SECOND_DEPARTURE + 3_000_000L // it has long been where it goes
            val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
            engine.onLocation(trip.legs[1].to, late)
            // While another ride is looked for the timetable is held, and then the look fails.
            (1L..5L).forEach { engine.onTick(late + it * 1_000L, holdsTimetable = true) }
            engine.goOnWithOldTimes()

            val waiting = engine.tickEverySecond(late + 6_000L, late + 900_000L)
            assertEquals(NavigationState.NAVIGATING, waiting.progress.state)
            assertEquals("the ride from here is still ahead", 2, waiting.progress.legIndex)
            assertEquals("no place is reached by standing at a station", emptySet<String>(), waiting.progress.completedPointIds)
            assertTrue(waiting.hasOldTimes)
            assertEquals("the next train got there", NavigationState.ARRIVING, engine.onLocation(trip.legs[2].to, late + 1_500_000L).progress.state)
        }
    }

    @Test
    fun `whoever is still at the station three minutes after the ride goes on with old times`() {
        val engine = NavigationEngine(tripWithWalkToTheStation())
        engine.start()
        fun hasOldTimesAfter(seconds: Long) =
            engine.whileSeenAt(listOf(northOfTheStation(20)), SECOND_DEPARTURE + seconds * 1_000L).last().update.hasOldTimes

        assertFalse(hasOldTimesAfter(seconds = -10))
        assertFalse("a late one can still come", hasOldTimesAfter(seconds = 180))
        assertEquals("guidance is on the ride all the same", 1, engine.progress.legIndex)
        assertTrue(hasOldTimesAfter(seconds = 190))
    }

    @Test
    fun `a ride is missed by whoever is at its station, not in the streets around or on the next ride`() {
        val engine = NavigationEngine(tripWithWalkToTheStation())
        engine.start()
        fun boardingAfter(seconds: Long, places: List<GeoPoint>) =
            engine.whileSeenAt(places, SECOND_DEPARTURE + seconds * 1_000L).last().update.boarding

        assertEquals(Boarding.UNKNOWN, boardingAfter(seconds = -10, listOf(northOfTheStation(20))))
        assertEquals(Boarding.UNKNOWN, boardingAfter(seconds = 180, listOf(northOfTheStation(20))))
        assertEquals(Boarding.MISSED, boardingAfter(seconds = 190, listOf(northOfTheStation(20))))
        assertEquals("on foot", Boarding.UNKNOWN, boardingAfter(seconds = 330, listOf(northOfTheStation(200))))
        assertEquals(Boarding.ABOARD, boardingAfter(seconds = 400, besideTheTracks(from = 20, to = 1_000, metersPerFix = 90)))
    }

    @Test
    fun `the clock ends no ride while the user is seen at its first station`() {
        val trip = tripWithWalkToTheStation().let { trip ->
            val twoMinutes = trip.legs[1].transit?.copy(arrivalTime = Instant.ofEpochMilli(SECOND_DEPARTURE + 120_000L).toString())
            trip.copy(legs = listOf(trip.legs[0], trip.legs[1].copy(transit = twoMinutes), trip.legs[2]))
        }
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))

        val waiting = engine.whileSeenAt(List(15) { northOfTheStation(20) }, SECOND_DEPARTURE)
        assertEquals("the ride is late", setOf(NavigationState.NAVIGATING), waiting.map { it.update.progress.state }.toSet())

        engine.tickEverySecond(SECOND_DEPARTURE + 150_000L, SECOND_DEPARTURE + 170_000L)
        assertEquals(NavigationState.NAVIGATING, engine.progress.state)
        engine.tickEverySecond(SECOND_DEPARTURE + 171_000L, SECOND_DEPARTURE + 173_000L)
        assertEquals("nobody has seen them for half a minute", 2, engine.progress.legIndex)
    }

    @Test
    fun `a change ends when the next ride leaves, even if GPS never reached the platform`() {
        val trip = tripWithChange(timed = true)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
        val nearPlatform = GeoPoint(0.0516, 0.0) // about 67 m short of it

        engine.onLocation(nearPlatform, SECOND_DEPARTURE - 60_000L)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(SECOND_DEPARTURE - 1_000L).progress.state)
        assertEquals(NavigationState.ARRIVING, engine.onTick(SECOND_DEPARTURE).progress.state)
        engine.onTick(SECOND_DEPARTURE)
        assertEquals(2, engine.onTick(SECOND_DEPARTURE).progress.legIndex)
    }

    @Test
    fun `a change is not ended by the timetable while the user is still far from the station`() {
        val trip = tripWithChange(timed = true)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))

        engine.onLocation(GeoPoint(0.0505, 0.0), SECOND_DEPARTURE) // on the walk, about 190 m short of it

        assertEquals(1, engine.progress.legIndex)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(SECOND_DEPARTURE).progress.state)
    }

    @Test
    fun `guidance moves to the ride the user is already on`() {
        val trip = tripWithChange(timed = true)
        val onSecondRide = GeoPoint(0.08, 0.0005)
        fun legAt(nowEpochMillis: Long): Int {
            val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
            return engine.onLocation(onSecondRide, nowEpochMillis).progress.legIndex
        }

        assertEquals(2, legAt(SECOND_DEPARTURE + 300_000L))
        assertEquals("the ride has not left yet", 1, legAt(SECOND_DEPARTURE - 300_000L))
    }

    @Test
    fun `whoever is late and walks beside the tracks is on foot until the station, where another ride is asked for`() {
        val trip = tripWithWalkToTheStation()
        val engine = NavigationEngine(trip)
        engine.start()

        val moments = engine.whileSeenAt(besideTheTracks(from = 1_000, to = 0, metersPerFix = 13), SECOND_DEPARTURE + 60_000L)

        val onFoot = moments.takeWhile { it.update.progress.state == NavigationState.NAVIGATING }
        assertTrue("the ride has been gone all the time", onFoot.size > 600)
        assertEquals(setOf(0), onFoot.map { it.legIndex }.toSet())
        val leaving = moments.first { it.update.progress.state == NavigationState.NEXT_STOP }
        assertEquals(0, leaving.legIndex)
        assertTrue(TransitRefreshPolicy.shouldRefresh(trip, leaving.update.progress, leaving.update.targetPointId, leaving.atEpochMillis))
    }

    @Test
    fun `positions that only tell the station do not put somebody on foot on the ride`() {
        val engine = NavigationEngine(tripWithWalkToTheStation())
        engine.start()
        // In turns 180 m too near and 180 m too far, which is more than they say of themselves.
        val wavering = besideTheTracks(from = 1_000, to = 400, metersPerFix = 13)
            .mapIndexed { index, place -> place.copy(latitude = place.latitude + (if (index % 2 == 0) -180 else 180) / 111_195.0) }

        val moments = engine.whileSeenAt(wavering, SECOND_DEPARTURE + 60_000L, accuracyMeters = 120.0)

        assertEquals(setOf(0), moments.map { it.legIndex }.toSet())
    }

    @Test
    fun `whoever strolls along the tracks while the ride leaves is not on it`() {
        val engine = NavigationEngine(tripWithWalkToTheStation())
        engine.start()
        val stroll = besideTheTracks(from = 500, to = 1_500, metersPerFix = 13) + besideTheTracks(from = 1_500, to = 200, metersPerFix = 13)

        val moments = engine.whileSeenAt(stroll, SECOND_DEPARTURE - 600_000L)

        assertEquals(setOf(0), moments.map { it.legIndex }.toSet())
    }

    @Test
    fun `a train that is late for the change is not taken for the next one, which goes back the same way`() {
        val change = tripWithChange(timed = true)
        val back = GeoPoint(0.03, 0.0).let { change.legs[2].copy(to = it, geometry = listOf(change.legs[2].from, it)) }
        val trip = change.copy(legs = listOf(change.legs[0], change.legs[1], back, leg(back.to, GeoPoint(0.02, 0.0), "b")))
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING))

        // The timetable has it there five minutes before the next one leaves, but it comes two minutes after that.
        val moments = engine.whileSeenAt((0..45).map { GeoPoint(0.02 + it * 0.00064, 0.0) }, SECOND_DEPARTURE - 330_000L)

        assertEquals("on the ride, and then by the timetable at the change", listOf(0, 1), moments.map { it.legIndex }.distinct())
    }

    @Test
    fun `a train that left early is taken up a little after its station, also when it stands on the way`() {
        val trip = tripWithWalkToTheStation()
        val engine = NavigationEngine(trip)
        engine.start()
        // At the far end of a long platform, from where it leaves half a minute before its time.
        engine.whileSeenAt(List(12) { northOfTheStation(160) }, SECOND_DEPARTURE - 150_000L)
        val ride = besideTheTracks(from = 160, to = 600, metersPerFix = 110) + List(12) { northOfTheStation(600) } +
            besideTheTracks(from = 600, to = 2_000, metersPerFix = 150)

        val moments = engine.whileSeenAt(ride, SECOND_DEPARTURE - 30_000L)

        assertEquals(listOf(0, 1), moments.map { it.legIndex }.distinct())
        val takenUpAt = checkNotNull(moments.first { it.legIndex == 1 }.update.currentLocation)
        assertTrue("as soon as it goes on", TourOptimizer.haversineMeters(trip.legs[1].from, takenUpAt) < 800.0)
    }

    @Test
    fun `with old times the next train is taken up a little after its station`() {
        val trip = tripWithWalkToTheStation()
        val longAfter = SECOND_DEPARTURE + 1_800_000L
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, state = NavigationState.NAVIGATING), hasOldTimes = true)

        // At the far end of a long platform, where nobody can tell so soon that this is the station.
        engine.whileSeenAt(List(12) { northOfTheStation(160) }, longAfter)
        assertEquals("still on the way to it", 0, engine.progress.legIndex)
        engine.whileSeenAt(besideTheTracks(from = 160, to = 400, metersPerFix = 40), longAfter + 120_000L)

        assertEquals(1, engine.progress.legIndex)
    }

    @Test
    fun `with old times a short ride is over at its last station`() {
        val trip = tripWithWalkToTheStation()
        val longAfter = SECOND_DEPARTURE + 1_800_000L
        val short = trip.legs[1].copy(to = northOfTheStation(280), geometry = listOf(trip.legs[1].from, northOfTheStation(280)))
        val withShortRide = trip.copy(legs = listOf(trip.legs[0], short, trip.legs[2]))
        val engine = NavigationEngine(withShortRide, NavigationProgress(trip.id, state = NavigationState.NAVIGATING), hasOldTimes = true)

        engine.whileSeenAt(List(30) { northOfTheStation(60) }, longAfter)
        assertEquals("waiting for it", 1, engine.progress.legIndex)
        engine.whileSeenAt(besideTheTracks(from = 60, to = 280, metersPerFix = 40), longAfter + 300_000L)

        assertEquals("off it again", 2, engine.progress.legIndex)
    }

    @Test
    fun `with old times another ride is asked for wherever in the station somebody waits, and not without a position`() {
        val trip = tripWithChange(timed = true)
        fun changing() = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING), hasOldTimes = true)
        val gone = SECOND_DEPARTURE + 300_000L
        for ((meters, accuracy) in listOf(20 to 10.0, 60 to 10.0, 120 to 10.0, 20 to 60.0, 60 to 120.0)) {
            val shortOfIt = GeoPoint(0.0522 - meters / 111_195.0, 0.0)

            val moments = changing().whileSeenAt(List(6) { shortOfIt }, gone, accuracy)

            val leaving = moments.filter { it.update.progress.state == NavigationState.NEXT_STOP }
            assertEquals("$meters m short of it, exact to $accuracy m", 1, leaving.size)
            assertTrue(leaving.single().let { TransitRefreshPolicy.shouldRefresh(trip, it.update.progress, it.update.targetPointId, it.atEpochMillis) })
            assertEquals("the ride is what comes next", 2, moments.last().legIndex)
        }
        assertEquals("nobody knows where they are", 1, changing().tickEverySecond(gone, gone + 1_200_000L).progress.legIndex)
    }

    @Test
    fun `with old times the first position after a change underground tells the next ride`() {
        val trip = tripWithChange(timed = true)
        val longAfter = SECOND_DEPARTURE + 1_800_000L
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING), hasOldTimes = true)

        engine.whileSeenAt(listOf(GeoPoint(0.0495, 0.0)), longAfter)
        assertEquals("changing", 1, engine.tickEverySecond(longAfter + 10_000L, longAfter + 400_000L).progress.legIndex)

        assertEquals(2, engine.onLocation(GeoPoint(0.06, 0.0), longAfter + 401_000L).progress.legIndex)
    }

    @Test
    fun `one position tells an app that was closed whether the user is on the ride or still on foot`() {
        val trip = tripWithWalkToTheStation()
        fun legAt(meters: Int): Int {
            val engine = NavigationEngine(trip, NavigationProgress(trip.id, state = NavigationState.NAVIGATING))
            return engine.onLocation(northOfTheStation(meters), SECOND_DEPARTURE + 60_000L).progress.legIndex
        }

        assertEquals("no further from the station than where the walk began", 0, legAt(900))
        assertEquals(1, legAt(2_500))
    }

    @Test
    fun `rides without a timetable are caught up at the station where the user gets off`() {
        val trip = tripWithChange(timed = false)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING))

        // The street can follow the line, so being along it proves nothing without a departure time.
        assertEquals(0, engine.onLocation(GeoPoint(0.08, 0.0), 1L).progress.legIndex)
        val update = engine.onLocation(GeoPoint(0.101, 0.0), 2L)

        assertEquals(2, update.progress.legIndex)
        assertEquals(NavigationState.ARRIVING, update.progress.state)
    }

    @Test
    fun `catching up never skips a chosen place`() {
        val trip = tripWithChange(timed = true)
        val withStop = trip.copy(legs = trip.legs.mapIndexed { index, leg -> if (index == 1) leg.copy(destinationPointId = "a") else leg })
        val engine = NavigationEngine(withStop, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))

        engine.onLocation(GeoPoint(0.08, 0.0), SECOND_DEPARTURE + 300_000L)

        assertEquals(1, engine.progress.legIndex)
    }

    @Test
    fun `leaving a station by another exit does not freeze the walking directions`() {
        val place = point("a", 0.01)
        fun step(instruction: String, latitude: Double) = RouteStep(instruction, 100.0, 80.0, GeoPoint(latitude, 0.0))
        val walk = leg(GeoPoint(0.0, 0.0), place.coordinate, "a")
            .copy(steps = listOf(step("first", 0.0), step("second", 0.002), step("third", 0.004), step("fourth", 0.006)))
        fun instructionsAfterMissingTheSecondTurn(mode: TravelMode): List<String> {
            val engine = NavigationEngine(plan(listOf(place), listOf(walk), dwellMinutes = 0).copy(mode = mode))
            engine.start()
            return listOf(0.004, 0.005, 0.006).mapIndexed { index, latitude ->
                engine.onLocation(GeoPoint(latitude, 0.0), index.toLong())
                walk.steps[engine.progress.stepIndex].instruction
            }
        }

        assertEquals(listOf("third", "third", "fourth"), instructionsAfterMissingTheSecondTurn(TravelMode.TRANSIT))
        // A road trip is planned again when the user leaves it, so its turns stay in order.
        assertEquals(listOf("first", "first", "first"), instructionsAfterMissingTheSecondTurn(TravelMode.WALK))
    }

    @Test
    fun `a place reached by a parallel street is ticked off, although no turn was near`() {
        val place = point("a", 0.004)
        val walk = leg(GeoPoint(0.0, 0.0), place.coordinate, "a").withTurnsAt(0.0, 0.001, 0.0025)
        val engine = NavigationEngine(plan(listOf(place), listOf(walk), dwellMinutes = 5).copy(mode = TravelMode.TRANSIT))
        engine.start()

        (0..40).forEach { engine.onLocation(GeoPoint(it * 0.0001, 0.0006), it * 10_000L) } // about 67 m beside the route
        assertEquals(NavigationState.NAVIGATING, engine.progress.state)
        listOf(410_000L, 420_000L).forEach { engine.onLocation(GeoPoint(0.004, 0.0002), it) }

        assertEquals(NavigationState.DWELLING, engine.onTick(421_000L).progress.state)
        assertEquals(setOf("a"), engine.progress.completedPointIds)
    }

    @Test
    fun `a walk with turns ends when its ride leaves, also without a position after the first`() {
        val change = tripWithChange(timed = true)
        val trip = change.copy(legs = change.legs.mapIndexed { index, leg -> if (index == 1) leg.withTurnsAt(0.05, 0.051, 0.0517) else leg })
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))

        engine.onLocation(GeoPoint(0.0502, 0.0), SECOND_DEPARTURE - 120_000L)
        val before = engine.tickEverySecond(SECOND_DEPARTURE - 119_000L, SECOND_DEPARTURE - 1_000L).progress

        assertEquals("still on the first turn of the walk", 1 to 0, before.legIndex to before.stepIndex)
        assertEquals(2, engine.tickEverySecond(SECOND_DEPARTURE, SECOND_DEPARTURE + 2_000L).progress.legIndex)
    }

    @Test
    fun `approaching the next maneuver advances spoken step`() {
        val start = GeoPoint(0.0, 0.0)
        val turn = GeoPoint(0.0005, 0.0)
        val stop = point("a", 0.001)
        val routeLeg = leg(start, stop.coordinate, "a").copy(
            steps = listOf(
                RouteStep("直行", 50.0, 30.0, start),
                RouteStep("右转", 50.0, 30.0, turn),
            ),
        )
        val engine = NavigationEngine(plan(listOf(stop), listOf(routeLeg), dwellMinutes = 0))
        engine.start()

        val update = engine.onLocation(turn, 1_000L)

        assertEquals(1, update.progress.stepIndex)
        assertEquals("右转", update.instruction)
    }

    @Test
    fun `Google guidance announces the next step's turn with its distance`() {
        val start = GeoPoint(0.0, 0.0)
        val turn = GeoPoint(0.0005, 0.0)
        val stop = point("a", 0.001)
        val routeLeg = leg(start, stop.coordinate, "a").copy(
            steps = listOf(
                RouteStep("向北出发", 50.0, 30.0, start),
                RouteStep("右转", 50.0, 30.0, turn),
            ),
        )
        val engine = NavigationEngine(plan(listOf(stop), listOf(routeLeg), dwellMinutes = 0))
        engine.start()

        val far = engine.onLocation(start, 1_000L)
        val near = engine.onLocation(GeoPoint(0.0001, 0.0), 2_000L)

        assertEquals("60 米后，右转", far.instruction)
        assertEquals("NAVIGATING:0:0", far.announcementKey)
        assertEquals("40 米后，右转", near.instruction)
        assertEquals("NAVIGATING:0:0:near", near.announcementKey)
    }

    @Test
    fun `AMap guidance tells the way of the current step up to its turn`() {
        val start = GeoPoint(0.0, 0.0)
        val turn = GeoPoint(0.0005, 0.0)
        val stop = point("a", 0.001)
        val routeLeg = leg(start, stop.coordinate, "a").copy(
            provider = MapProvider.AMAP,
            steps = listOf(
                RouteStep("沿某路向北步行56米右转", 56.0, 40.0, start, TurnKind.RIGHT),
                RouteStep("步行55米到达目的地", 55.0, 40.0, turn),
            ),
        )
        val engine = NavigationEngine(plan(listOf(stop), listOf(routeLeg), dwellMinutes = 0))
        engine.start()

        assertEquals("the words hold the distance already", "沿某路向北步行56米右转", engine.onLocation(start, 1_000L).instruction)
        val closer = engine.onLocation(GeoPoint(0.0001, 0.0), 2_000L)
        assertEquals("further on only the turn is ahead", "40 米后，右转", closer.instruction)
    }

    @Test
    fun `guidance distances read the way a voice prompt says them`() {
        fun spokenAt(meters: Double) = Guidance(turn = null, instruction = "右转", distanceMeters = meters).spoken()

        assertEquals("a turn right here needs no distance", "右转", spokenAt(19.0))
        assertEquals("340 米后，右转", spokenAt(344.0))
        assertEquals("1.0 公里后，右转", spokenAt(999.0))
        assertEquals("1.2 公里后，右转", spokenAt(1_240.0))
    }

    @Test
    fun `a fix too coarse to use changes nothing, and the position counts as old after 30 seconds`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val engine = NavigationEngine(plan)
        val farFromRoute = GeoPoint(0.0005, 0.0045) // about 500 m beside the route
        engine.start()
        val onRoute = engine.onLocation(GeoPoint(0.0, 0.0), 0L, accuracyMeters = 10.0)
        val progressOnRoute = engine.progress

        val coarse = (2_000L..60_000L step 2_000L).map { now -> now to engine.onLocation(farFromRoute, now, accuracyMeters = 300.0) }

        coarse.forEach { (now, update) ->
            assertFalse("no new route is asked for at $now", update.requestReroute)
            assertNull("the shown position stays where it was at $now", update.currentLocation)
            assertEquals(onRoute.remainingDistanceMeters, update.remainingDistanceMeters, 0.0)
            assertEquals("old only after 30 seconds, at $now", now > 30_000L, update.isLocationStale)
        }
        assertEquals(progressOnRoute, engine.progress)
        // The off-route clock starts only when a precise fix says the same.
        assertFalse(engine.onLocation(farFromRoute, 62_000L, accuracyMeters = 10.0).requestReroute)
        val precise = engine.onLocation(farFromRoute, 77_000L, accuracyMeters = 10.0)
        assertTrue(precise.requestReroute)
        assertFalse(precise.isLocationStale)
    }

    @Test
    fun `only a precise fix arrives at a chosen place`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val nearPlace = GeoPoint(0.00082, 0.0) // about 20 m short of it
        val engine = NavigationEngine(plan)
        engine.start()

        val rough = engine.onLocation(nearPlace, 1_000L, accuracyMeters = 100.0)

        assertEquals(NavigationState.NAVIGATING, rough.progress.state)
        assertEquals("it is still shown, as a rough position", nearPlace, rough.currentLocation)
        assertEquals(100.0, rough.currentLocationAccuracyMeters)
        assertEquals(NavigationState.ARRIVING, engine.onLocation(nearPlace, 2_000L, accuracyMeters = 10.0).progress.state)
    }

    @Test
    fun `a fix that only tells the station leaves the turns and the off-route clock alone`() {
        val start = GeoPoint(0.0, 0.0)
        val turn = GeoPoint(0.0005, 0.0)
        val stop = point("a", 0.001)
        val routeLeg = leg(start, stop.coordinate, "a").copy(
            steps = listOf(RouteStep("向北出发", 50.0, 30.0, start), RouteStep("右转", 50.0, 30.0, turn)),
        )
        val farFromRoute = GeoPoint(0.0005, 0.0045) // about 500 m beside the route
        val engine = NavigationEngine(plan(listOf(stop), listOf(routeLeg), dwellMinutes = 0))
        engine.start()
        val precise = engine.onLocation(start, 0L, accuracyMeters = 10.0)

        val atTurn = engine.onLocation(turn, 2_000L, accuracyMeters = 100.0)
        val offRoute = (4_000L..64_000L step 2_000L).map { now -> engine.onLocation(farFromRoute, now, accuracyMeters = 100.0) }

        assertEquals(0, atTurn.progress.stepIndex)
        assertEquals("distances are still measured from the last precise fix", precise.instruction, atTurn.instruction)
        assertEquals(precise.remainingDistanceMeters, atTurn.remainingDistanceMeters, 0.0)
        assertTrue(offRoute.none { it.requestReroute })
        assertNull(engine.progress.offRouteSinceEpochMillis)
        assertEquals("the rough position is what the map shows", farFromRoute, offRoute.last().currentLocation)
        assertFalse("a fix every two seconds keeps the position current", offRoute.last().isLocationStale)
    }

    @Test
    fun `a fix that tells the station moves guidance to the ride the user is already on`() {
        val trip = tripWithChange(timed = true)
        val onSecondRide = GeoPoint(0.08, 0.0005)
        fun legAt(accuracyMeters: Double): Int {
            val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
            return engine.onLocation(onSecondRide, SECOND_DEPARTURE + 300_000L, accuracyMeters).progress.legIndex
        }

        assertEquals(2, legAt(accuracyMeters = 100.0))
        assertEquals("a coarser fix cannot tell the line", 1, legAt(accuracyMeters = 300.0))
    }

    @Test
    fun `a fix that tells the station ends a ride without a timetable`() {
        val trip = tripWithChange(timed = false)
        val pastStation = GeoPoint(0.051, 0.0) // about 111 m past the first ride's last station
        fun stateAt(accuracyMeters: Double): NavigationState {
            val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING))
            return engine.onLocation(pastStation, 1L, accuracyMeters).progress.state
        }

        assertEquals(NavigationState.ARRIVING, stateAt(accuracyMeters = 100.0))
        assertEquals(NavigationState.NAVIGATING, stateAt(accuracyMeters = 300.0))
    }

    @Test
    fun `a fix that tells the station lets the timetable end a change`() {
        val trip = tripWithChange(timed = true)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
        val nearPlatform = GeoPoint(0.0509, 0.0) // about 145 m short of it, and 100 m from where the change began

        val rough = engine.onLocation(nearPlatform, SECOND_DEPARTURE - 20_000L, accuracyMeters = 45.0)

        assertEquals("one position from there is not enough to end a walk", NavigationState.NAVIGATING, rough.progress.state)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(SECOND_DEPARTURE - 1_000L).progress.state)
        assertEquals(NavigationState.ARRIVING, engine.onTick(SECOND_DEPARTURE).progress.state)
    }

    @Test
    fun `a position nobody refreshed counts as old 30 seconds after the engine first hears the time`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val engine = NavigationEngine(plan, NavigationProgress(plan.id, state = NavigationState.NAVIGATING))
        val start = GeoPoint(0.0, 0.0)

        assertFalse(engine.onTick(1_000_000L).isLocationStale)
        assertFalse(engine.onTick(1_030_000L).isLocationStale)
        assertTrue(engine.onTick(1_030_001L).isLocationStale)
        assertTrue("a fix too coarse to use is not news", engine.onLocation(start, 1_031_000L, accuracyMeters = 300.0).isLocationStale)
        assertFalse(engine.onLocation(start, 1_032_000L, accuracyMeters = 100.0).isLocationStale)
        assertFalse(engine.onTick(1_062_000L).isLocationStale)
        assertTrue(engine.onTick(1_062_001L).isLocationStale)
    }

    @Test
    fun `a fix whose accuracy nobody gave is taken as too coarse, and one passed without accuracy as precise`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val engine = NavigationEngine(plan)
        engine.start()

        val unknown = engine.onLocation(plan.legs[0].to, 1_000L, accuracyMeters = Double.POSITIVE_INFINITY)

        assertEquals(NavigationState.NAVIGATING, unknown.progress.state)
        assertNull(unknown.currentLocation)
        assertEquals(NavigationState.ARRIVING, engine.onLocation(plan.legs[0].to, 2_000L).progress.state)
    }

    @Test
    fun `with no position after the first ride, guidance moves to the second ride when it leaves`() {
        val trip = tripWithChange(timed = true)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING))
        val firstArrival = SECOND_DEPARTURE - 300_000L

        // The timetable ends the first ride, as it always did.
        assertEquals(1, engine.tickEverySecond(firstArrival - 60_000L, firstArrival + 2_000L).progress.legIndex)
        val beforeTheRideLeaves = engine.tickEverySecond(firstArrival + 3_000L, SECOND_DEPARTURE - 1_000L)
        assertEquals(1, beforeTheRideLeaves.progress.legIndex)
        assertEquals(NavigationState.NAVIGATING, beforeTheRideLeaves.progress.state)
        assertTrue(beforeTheRideLeaves.isLocationStale)

        assertEquals(NavigationState.ARRIVING, engine.onTick(SECOND_DEPARTURE).progress.state)
        val onTheSecondRide = engine.tickEverySecond(SECOND_DEPARTURE + 1_000L, SECOND_DEPARTURE + 2_000L)
        assertEquals(2, onTheSecondRide.progress.legIndex)
        assertEquals(NavigationState.NAVIGATING, onTheSecondRide.progress.state)
    }

    @Test
    fun `with no position the timetable never ends a walk to a chosen place`() {
        val trip = tripWithChange(timed = true)
        val withStop = trip.copy(legs = trip.legs.mapIndexed { index, leg -> if (index == 1) leg.copy(destinationPointId = "a") else leg })
        val engine = NavigationEngine(withStop, NavigationProgress(trip.id, legIndex = 0, state = NavigationState.NAVIGATING))

        val later = engine.tickEverySecond(SECOND_DEPARTURE - 360_000L, SECOND_DEPARTURE + 600_000L)

        assertTrue(later.isLocationStale)
        assertEquals("the first ride ended by its timetable", 1, later.progress.legIndex)
        assertEquals(NavigationState.NAVIGATING, later.progress.state)
        assertTrue(later.progress.completedPointIds.isEmpty())
    }

    @Test
    fun `a current position away from the station keeps the change open when the ride leaves`() {
        val trip = tripWithChange(timed = true)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
        val onTheWalk = GeoPoint(0.0505, 0.0) // about 190 m short of the platform

        engine.onLocation(onTheWalk, SECOND_DEPARTURE - 20_000L, accuracyMeters = 20.0)

        assertEquals(NavigationState.NAVIGATING, engine.onTick(SECOND_DEPARTURE).progress.state)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(SECOND_DEPARTURE + 10_000L).progress.state)
        // Thirty seconds without a position, and the timetable is all there is.
        assertEquals(NavigationState.ARRIVING, engine.onTick(SECOND_DEPARTURE + 10_001L).progress.state)
    }

    @Test
    fun `with no position the walk to a ride without a departure time stays open`() {
        val trip = tripWithChange(timed = false)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))

        val later = engine.tickEverySecond(SECOND_DEPARTURE - 60_000L, SECOND_DEPARTURE + 600_000L)

        assertTrue(later.isLocationStale)
        assertEquals(1, later.progress.legIndex)
        assertEquals(NavigationState.NAVIGATING, later.progress.state)
    }

    @Test
    fun `a new engine trusts the timetable alone only after 30 seconds without a position`() {
        val trip = tripWithChange(timed = true)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, legIndex = 1, state = NavigationState.NAVIGATING))
        val created = SECOND_DEPARTURE + 60_000L // the ride has already left

        assertEquals(NavigationState.NAVIGATING, engine.onTick(created).progress.state)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(created + 30_000L).progress.state)
        assertEquals(NavigationState.ARRIVING, engine.onTick(created + 30_001L).progress.state)
    }

    @Test
    fun `a trip with an underground change runs by the timetable with no position at all`() {
        val change = tripWithChange(timed = true)
        val walkToTheStation = leg(GeoPoint(-0.002, 0.0), GeoPoint(0.0, 0.0), null)
        val trip = change.copy(legs = listOf(walkToTheStation) + change.legs)
        val engine = NavigationEngine(trip, NavigationProgress(trip.id, state = NavigationState.NAVIGATING))
        val firstDeparture = SECOND_DEPARTURE - 900_000L
        val end = SECOND_DEPARTURE + 900_000L

        val legAt = (firstDeparture - 120_000L..end step 1_000L).associateWith { now -> engine.onTick(now).progress.legIndex }

        assertEquals("walking to the first station", 0, legAt[firstDeparture - 1_000L])
        assertEquals("on the first ride once it leaves", 1, legAt[firstDeparture + 2_000L])
        assertEquals("still on it a second before it arrives", 1, legAt[SECOND_DEPARTURE - 301_000L])
        assertEquals("changing once it arrives", 2, legAt[SECOND_DEPARTURE - 298_000L])
        assertEquals("still changing a second before the next ride leaves", 2, legAt[SECOND_DEPARTURE - 1_000L])
        assertEquals("on the second ride once it leaves", 3, legAt[SECOND_DEPARTURE + 2_000L])
        assertEquals("walking to the place once it arrives", 4, legAt[SECOND_DEPARTURE + 602_000L])
        // A chosen place is reached by position alone, so the trip waits on its last walk.
        assertEquals(4, legAt[end])
        assertEquals(NavigationState.NAVIGATING, engine.progress.state)
        assertTrue(engine.progress.completedPointIds.isEmpty())
        // Outside the exit the position is back, and the walk ends at the place as it always did.
        val atThePlace = engine.onLocation(trip.legs.last().to, end + 1_000L, accuracyMeters = 10.0)
        assertEquals(NavigationState.ARRIVING, atThePlace.progress.state)
        assertFalse(atThePlace.isLocationStale)
    }

    @Test
    fun `the last usable fix is remembered with its time, in memory only`() {
        val plan = planWithTwoStops(dwellMinutes = 0)
        val start = GeoPoint(0.0, 0.0)
        val engine = NavigationEngine(plan)
        engine.start()
        assertNull(engine.lastUsableFix)

        engine.onLocation(start, 1_000L, accuracyMeters = 100.0)
        engine.onLocation(GeoPoint(0.0005, 0.0), 2_000L, accuracyMeters = 300.0)

        assertEquals("a fix too coarse to use is not remembered", TimedLocation(start, 1_000L), engine.lastUsableFix)
        // Nothing of it is saved: an engine made from the same progress starts without one.
        assertNull(NavigationEngine(plan, engine.progress).lastUsableFix)
    }

    /** Ticks once a second, as the service does, and returns the last update. */
    private fun NavigationEngine.tickEverySecond(fromEpochMillis: Long, untilEpochMillis: Long): NavigationUpdate =
        (fromEpochMillis..untilEpochMillis step 1_000L).map(::onTick).last()

    /** A ride, a 244 m change, a second ride and the walk to the chosen place, all northwards. */
    private fun tripWithChange(timed: Boolean): TourPlan {
        val place = point("b", 0.11)
        fun ride(from: Double, to: Double, departure: Long) = leg(GeoPoint(from, 0.0), GeoPoint(to, 0.0), null).copy(
            mode = TravelMode.TRANSIT,
            transit = TransitLegDetails(
                vehicleMode = "TRAIN",
                departureTime = Instant.ofEpochMilli(departure).toString().takeIf { timed },
                arrivalTime = Instant.ofEpochMilli(departure + 600_000L).toString().takeIf { timed },
            ),
        )
        val legs = listOf(
            ride(0.0, 0.05, SECOND_DEPARTURE - 900_000L),
            leg(GeoPoint(0.05, 0.0), GeoPoint(0.0522, 0.0), null),
            ride(0.0522, 0.1, SECOND_DEPARTURE),
            leg(GeoPoint(0.1, 0.0), place.coordinate, place.id),
        )
        return plan(listOf(place), legs, dwellMinutes = 0).copy(mode = TravelMode.TRANSIT)
    }

    /** A walk of 1.4 km to the station where the second ride of [tripWithChange] begins, by a street away from its tracks. */
    private fun tripWithWalkToTheStation(): TourPlan {
        val trip = tripWithChange(timed = true)
        val station = trip.legs[2].from
        val place = GeoPoint(northOfTheStation(1_000).latitude, 0.004)
        val walk = leg(place, station, null).copy(geometry = listOf(place, GeoPoint(station.latitude, place.longitude), station))
        return trip.copy(legs = listOf(walk) + trip.legs.drop(2))
    }

    /** 55 m beside the tracks of the second ride of [tripWithChange], this far from where it begins. */
    private fun northOfTheStation(meters: Int) = GeoPoint(0.0522 + meters / 111_195.0, 0.0005)

    private fun besideTheTracks(from: Int, to: Int, metersPerFix: Int): List<GeoPoint> {
        val fixes = abs(to - from) / metersPerFix
        return (0..fixes).map { northOfTheStation(from + (to - from) * it / fixes) }
    }

    private data class Moment(val atEpochMillis: Long, val update: NavigationUpdate) {
        val legIndex: Int get() = update.progress.legIndex
    }

    /** Each second of somebody who is seen at the next of [places] every ten seconds. */
    private fun NavigationEngine.whileSeenAt(
        places: List<GeoPoint>,
        fromEpochMillis: Long,
        accuracyMeters: Double = 10.0,
    ): List<Moment> = places.flatMapIndexed { index, place ->
        (0L..9L).map { second ->
            val now = fromEpochMillis + index * 10_000L + second * 1_000L
            Moment(now, if (second == 0L) onLocation(place, now, accuracyMeters) else onTick(now))
        }
    }

    @Test
    fun `all four modes reroute on a sustained detour but not a brief positioning error`() {
        val away = GeoPoint(0.001, 0.003)
        for (mode in TravelMode.entries) {
            val base = planWithTwoStops(0)
            val trip = base.copy(mode = mode, legs = base.legs.map {
                it.copy(mode = if (mode == TravelMode.TRANSIT) TravelMode.WALK else mode)
            })
            val engine = NavigationEngine(trip)
            engine.start()
            assertFalse(engine.onLocation(away, 0).requestReroute)
            assertFalse(engine.onLocation(trip.legs.first().from, 5_000).requestReroute)
            assertFalse(engine.onLocation(away, 10_000).requestReroute)
            assertTrue(mode.name, engine.onLocation(away, 25_000).requestReroute)
            assertFalse(engine.onLocation(away, 30_000).requestReroute)
        }
    }

    @Test
    fun `a train detour needs a precise stop away from the track before routing on foot`() {
        val line = List(12) { GeoPoint(it * 0.001, 0.0) }
        val train = leg(line.first(), line.last(), null).copy(
            geometry = line, transit = TransitLegDetails("TRAIN"), mode = TravelMode.TRANSIT,
        )
        val engine = NavigationEngine(plan(emptyList(), listOf(train), 0))
        engine.start()
        val away = GeoPoint(0.004, 0.005)
        assertFalse(engine.onLocation(away, 0).requestReroute)
        assertFalse(engine.onLocation(GeoPoint(0.005, 0.005), 16_000).requestReroute)
        assertFalse(engine.onLocation(away, 30_000, 300.0).requestReroute)
        assertFalse(engine.onLocation(away, 40_000).requestReroute)
        assertFalse(engine.onLocation(away, 55_000).requestReroute)
        assertTrue(engine.onLocation(away, 70_000).requestReroute)
    }

    @Test
    fun `delayed bus clears the pending missed connection`() {
        val walk = leg(GeoPoint(0.0, 0.0), GeoPoint(0.01, 0.0), null).copy(distanceMeters = 1100.0, durationSeconds = 900.0)
        val ride = leg(walk.to, GeoPoint(0.1, 0.0), "a").copy(
            mode = TravelMode.TRANSIT, transit = TransitLegDetails("BUS", departureTime = "2026-01-01T10:03:00Z"),
        )
        val trip = plan(listOf(point("a", 0.1)), listOf(walk, ride), 0).copy(mode = TravelMode.TRANSIT)
        val now = Instant.parse("2026-01-01T10:00:00Z").toEpochMilli()
        val engine = NavigationEngine(trip)
        engine.start()
        val update = engine.onLocation(walk.from, now)
        val risk = ConnectionRisk()
        assertNull(risk.check(trip, update, now))
        assertTrue(risk.warning)
        val delayed = ride.copy(transit = ride.transit!!.copy(departureTime = "2026-01-01T10:30:00Z", realtime = true))
        assertNull(risk.check(trip.copy(legs = listOf(walk, delayed)), update, now + 15_000))
        assertFalse(risk.warning)
        assertNull(risk.check(trip, update, now + 20_000))
        assertEquals(ride.transit, risk.check(trip, update, now + 35_000)?.ride)
        assertNull(risk.check(trip, update.copy(boarding = Boarding.ABOARD), now + 36_000))
        assertNull(risk.check(trip, update.copy(isLocationLost = true), now + 37_000))
    }

    @Test
    fun `replanning a missed transfer begins at the interchange and keeps the current train`() {
        val now = Instant.parse("2026-01-01T10:00:00Z").toEpochMilli()
        val current = leg(GeoPoint(0.0, 0.0), GeoPoint(0.2, 0.0), null).copy(
            mode = TravelMode.TRANSIT, transit = TransitLegDetails("TRAIN", arrivalTime = "2026-01-01T10:10:00Z"),
        )
        val walk = leg(current.to, GeoPoint(0.201, 0.0), null).copy(durationSeconds = 240.0)
        val next = leg(walk.to, GeoPoint(0.3, 0.0), "a").copy(
            mode = TravelMode.TRANSIT, transit = TransitLegDetails("BUS", departureTime = "2026-01-01T10:11:00Z"),
        )
        val trip = plan(listOf(point("a", 0.3)), listOf(current, walk, next), 0)
        val update = NavigationEngine(trip).start().copy(boarding = Boarding.ABOARD)
        val risk = ConnectionRisk()
        assertNull(risk.check(trip, update, now))
        val change = requireNotNull(risk.check(trip, update, now + 15_000))
        assertEquals(current, change.keepRide)
        assertEquals(current.to, change.origin)
        assertEquals(now + 600_000, change.startMillis)
        assertEquals(next.transit, change.ride)
    }

    private fun planWithTwoStops(dwellMinutes: Int): TourPlan {
        val start = GeoPoint(0.0, 0.0)
        val first = point("a", 0.001)
        val second = point("b", 0.002)
        return plan(
            points = listOf(first, second),
            legs = listOf(
                leg(start, first.coordinate, first.id),
                leg(first.coordinate, second.coordinate, second.id),
            ),
            dwellMinutes = dwellMinutes,
        )
    }

    private fun plan(
        points: List<PilgrimagePoint>,
        legs: List<TourLeg>,
        dwellMinutes: Int,
    ) = TourPlan(
        id = "tour",
        anime = Anime(1, "Test"),
        selectedPoints = points,
        orderedPoints = points,
        legs = legs,
        mode = legs.first().mode,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = legs.sumOf { it.durationSeconds },
        attribution = emptyList(),
        dwellMinutes = dwellMinutes,
    )

    private fun leg(from: GeoPoint, to: GeoPoint, destinationPointId: String?) = TourLeg(
        from = from,
        to = to,
        mode = TravelMode.WALK,
        geometry = listOf(from, to),
        steps = emptyList(),
        distanceMeters = 111.0,
        durationSeconds = 60.0,
        source = "test",
        destinationPointId = destinationPointId,
    )

    private fun TourLeg.withTurnsAt(vararg latitudes: Double): TourLeg =
        copy(steps = latitudes.map { RouteStep("turn at $it", 100.0, 80.0, GeoPoint(it, 0.0)) })

    private fun point(id: String, latitude: Double) = PilgrimagePoint(
        id = id,
        name = id,
        coordinate = GeoPoint(latitude, 0.0),
    )

    private companion object {
        val SECOND_DEPARTURE: Long = Instant.parse("2026-12-17T01:27:00Z").toEpochMilli()
    }
}
