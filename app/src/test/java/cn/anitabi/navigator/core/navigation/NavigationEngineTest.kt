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
import java.time.Instant
import java.time.OffsetDateTime
import org.junit.Assert.assertFalse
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
        engine.onTick(122_000L)
        assertEquals(NavigationState.COMPLETED, engine.onTick(122_001L).progress.state)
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
        engine.onTick(3L)
        assertEquals(NavigationState.NEXT_STOP, engine.progress.state)
        assertEquals(NavigationState.COMPLETED, engine.onTick(4L).progress.state)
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
    fun `AMap guidance announces the current step's own turn`() {
        val start = GeoPoint(0.0, 0.0)
        val turn = GeoPoint(0.0005, 0.0)
        val stop = point("a", 0.001)
        val routeLeg = leg(start, stop.coordinate, "a").copy(
            provider = MapProvider.AMAP,
            steps = listOf(
                RouteStep("沿路直行后右转", 50.0, 30.0, start),
                RouteStep("到达终点", 50.0, 30.0, turn),
            ),
        )
        val engine = NavigationEngine(plan(listOf(stop), listOf(routeLeg), dwellMinutes = 0))
        engine.start()

        assertEquals("60 米后，沿路直行后右转", engine.onLocation(start, 1_000L).instruction)
    }

    @Test
    fun `guidance distances read the way a voice prompt says them`() {
        assertEquals("10 米", formatGuidanceDistance(4.0))
        assertEquals("340 米", formatGuidanceDistance(344.0))
        assertEquals("1.0 公里", formatGuidanceDistance(999.0))
        assertEquals("1.2 公里", formatGuidanceDistance(1_240.0))
    }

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

    private fun point(id: String, latitude: Double) = PilgrimagePoint(
        id = id,
        name = id,
        coordinate = GeoPoint(latitude, 0.0),
    )

    private companion object {
        val SECOND_DEPARTURE: Long = Instant.parse("2026-12-17T01:27:00Z").toEpochMilli()
    }
}
