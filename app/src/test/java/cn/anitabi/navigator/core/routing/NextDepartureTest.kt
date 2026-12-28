package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextDepartureTest {
    private val start = Instant.parse("2026-12-28T14:20:00Z")
    private val missed = TransitLegDetails(
        "BUS", line = "A", departureStop = "West", direction = "East",
        departureTime = "2026-12-28T14:16:00Z", laterDepartures = listOf("2026-12-28T14:46:00Z"),
    )
    private val next = missed.copy(departureTime = missed.laterDepartures.single(), arrivalTime = "2026-12-28T15:20:00Z")
    private val other = next.copy(line = "B", departureTime = "2026-12-28T14:25:00Z", arrivalTime = "2026-12-28T15:00:00Z")

    private fun journey(vararg rides: TransitLegDetails): TransitJourney {
        val legs = rides.map {
            TourLeg(GeoPoint(0.0, 0.0), GeoPoint(0.01, 0.0), TravelMode.TRANSIT, emptyList(), emptyList(),
                1000.0, 900.0, "test", transit = it)
        }
        return TransitJourney(legs, start.toString(), rides.last().arrivalTime!!)
    }

    @Test
    fun `prefer the same line even if the alternative arrives twenty minutes earlier`() = runBlocking {
        val result = nextJourney(missed, start) { if (it == start) journey(other) else journey(next) }
        assertEquals(journey(next), result)
    }

    @Test
    fun `wrong direction or impossible connection cannot displace a viable alternative`() = runBlocking {
        val wrong = next.copy(direction = "West")
        assertFalse(wrong.sameServiceAs(missed))
        for (bad in listOf(journey(wrong), journey(next, other), journey(next.copy(cancelled = true)))) {
            assertEquals(journey(other), nextJourney(missed, start) { if (it == start) journey(other) else bad })
        }
    }

    @Test
    fun `a second lookup leaves time to walk to the original stop`() = runBlocking {
        val requests = mutableListOf<Instant>()
        val result = nextJourney(missed, start, accessSeconds = 600.0) {
            requests += it
            if (it == start) journey(other) else journey(next)
        }
        assertEquals(listOf(start, Instant.parse("2026-12-28T14:35:00Z")), requests)
        assertEquals(journey(next), result)
    }

    @Test
    fun `an empty timetable lookup does not discard an available alternative`() = runBlocking {
        val result = nextJourney(missed, start) {
            if (it == start) journey(other)
            else throw TransitSegmentUnavailableException(1, 1, GeoPoint(0.0, 0.0), GeoPoint(0.01, 0.0))
        }
        assertEquals(journey(other), result)
    }

    @Test
    fun `a cancelled last bus does not become a valid trip`() = runBlocking {
        val failure = runCatching { nextJourney(missed, start) { journey(next.copy(cancelled = true)) } }
        assertTrue(failure.exceptionOrNull() is TransitRideUnavailableException)
    }
}
