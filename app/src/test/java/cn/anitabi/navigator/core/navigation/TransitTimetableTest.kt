package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitTimetableTest {
    private val departure = "2026-12-17T10:27:00+09:00"
    private val arrival = "2026-12-17T10:41:00+09:00"
    private val departureMillis = OffsetDateTime.parse(departure).toInstant().toEpochMilli()

    @Test
    fun `a walk to a ride with a departure time ends when that ride leaves`() {
        val trip = trip(walk(), ride(departure, arrival), walk(destinationPointId = "place"))

        assertEquals(departureMillis, trip.nextRideDepartureMillis(legIndex = 0))
        assertTrue(trip.legEndsByTimetable(legIndex = 0))
    }

    @Test
    fun `a walk to a chosen place never ends by the timetable`() {
        val toThePlace = trip(walk(destinationPointId = "place"), ride(departure, arrival))

        assertNull(toThePlace.nextRideDepartureMillis(legIndex = 0))
        assertFalse(toThePlace.legEndsByTimetable(legIndex = 0))
        // Neither does the last walk of a trip, which has no ride after it.
        val lastWalk = trip(ride(departure, arrival), walk(destinationPointId = "place"))
        assertFalse(lastWalk.legEndsByTimetable(legIndex = 1))
    }

    @Test
    fun `a ride ends by the timetable only when it has an arrival time`() {
        val trip = trip(ride(departure, arrival), ride(departure, arrival = null), ride(departure, arrival, "place"))

        assertTrue(trip.legEndsByTimetable(legIndex = 0))
        assertFalse(trip.legEndsByTimetable(legIndex = 1))
        assertTrue("a ride that ends at a chosen place arrives by its timetable, as before", trip.legEndsByTimetable(legIndex = 2))
        assertNull("a ride is not a walk to the next ride", trip.nextRideDepartureMillis(legIndex = 0))
    }

    @Test
    fun `a ride that left without the user keeps its line and its stops, and none of its times`() {
        val middle = GeoPoint(31.25, 121.47)
        val ride = TransitLegDetails(
            vehicleMode = "SUBWAY", line = "2", arrivalStop = "North", departureTime = departure, arrivalTime = arrival, realtime = true,
            scheduledDepartureTime = departure, scheduledArrivalTime = arrival, laterDepartures = listOf(arrival),
            intermediateStops = listOf(RideStop("Middle", arrivalTime = departure, platform = "2", coordinate = middle)),
        )
        val withoutTimes = TransitLegDetails(
            vehicleMode = "SUBWAY", line = "2", arrivalStop = "North",
            intermediateStops = listOf(RideStop("Middle", coordinate = middle)),
        )

        assertEquals(withoutTimes, ride.withTimesThatHold(hasOldTimes = true, departureMillis))
        assertEquals("it can still be caught", ride, ride.withTimesThatHold(hasOldTimes = true, departureMillis - 1))
        assertEquals("the user is on it", ride, ride.withTimesThatHold(hasOldTimes = false, departureMillis))
    }

    @Test
    fun `a walk to a ride without a departure time has no timetable to end by`() {
        val untimed = trip(walk(), ride(departure = null, arrival = arrival))
        val unreadable = trip(walk(), ride(departure = "10:27", arrival = "10:41"))

        assertFalse(untimed.legEndsByTimetable(legIndex = 0))
        assertNull(unreadable.nextRideDepartureMillis(legIndex = 0))
        assertFalse("a time without a date and an offset is no timetable", unreadable.legEndsByTimetable(legIndex = 1))
    }

    @Test
    fun `nothing ends by the timetable on a road trip or outside the trip`() {
        val transit = trip(walk(), ride(departure, arrival))
        val road = transit.copy(mode = TravelMode.WALK)

        assertNull(road.nextRideDepartureMillis(legIndex = 0))
        assertFalse(road.legEndsByTimetable(legIndex = 0))
        assertFalse(transit.legEndsByTimetable(legIndex = -1))
        assertFalse(transit.legEndsByTimetable(legIndex = 2))
    }

    private fun walk(destinationPointId: String? = null) = TourLeg(
        from = GeoPoint(0.0, 0.0),
        to = GeoPoint(0.001, 0.0),
        mode = TravelMode.WALK,
        geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.001, 0.0)),
        steps = emptyList(),
        distanceMeters = 111.0,
        durationSeconds = 90.0,
        source = "test",
        destinationPointId = destinationPointId,
    )

    private fun ride(departure: String?, arrival: String?, destinationPointId: String? = null) = walk(destinationPointId).copy(
        mode = TravelMode.TRANSIT,
        transit = TransitLegDetails(vehicleMode = "SUBWAY", departureTime = departure, arrivalTime = arrival),
    )

    private fun trip(vararg legs: TourLeg): TourPlan {
        val place = PilgrimagePoint("place", "Place", GeoPoint(0.001, 0.0))
        return TourPlan(
            id = "tour",
            anime = Anime(1, "Test"),
            selectedPoints = listOf(place),
            orderedPoints = listOf(place),
            legs = legs.toList(),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = legs.sumOf { it.durationSeconds },
            attribution = emptyList(),
        )
    }
}
