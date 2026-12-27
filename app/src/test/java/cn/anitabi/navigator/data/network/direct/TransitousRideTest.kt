package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.backend.BackendTransitNotice
import cn.anitabi.navigator.data.network.backend.BackendTransitStop
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Transitous tells about a ride, asked by the app itself. All names are made up. */
class TransitousRideTest {
    @Test
    fun `a ride that is followed has its planned times beside the expected ones`() {
        val ride = readRide(leg(), emptyList())
        assertTrue(ride.realtime)
        assertEquals("2026-12-28T00:03:00Z" to "2026-12-28T00:00:00Z", ride.departureTime to ride.scheduledDepartureTime)
        assertEquals("2026-12-28T00:20:00Z" to "2026-12-28T00:18:00Z", ride.arrivalTime to ride.scheduledArrivalTime)
        assertEquals("the platform of today before the usual one", "4", ride.departurePlatform)
        assertEquals("7", ride.arrivalPlatform)
        assertEquals(
            listOf(BackendTransitStop("Stop M", "2026-12-28T00:09:00Z", "2026-12-28T00:10:00Z", "2026-12-28T00:07:00Z", "2026-12-28T00:08:00Z", "2")),
            ride.stops,
        )
        assertEquals("a stop without a name still counts", 3, ride.stopCount)
    }

    @Test
    fun `without live data the plan is all there is`() {
        val ride = readRide(leg(realTime = false), emptyList())
        assertFalse(ride.realtime)
        assertNull(ride.scheduledDepartureTime)
        assertNull(ride.scheduledArrivalTime)
        assertNull(ride.stops.single().scheduledArrivalTime)
        assertEquals("2026-12-28T00:03:00Z", ride.departureTime)
    }

    @Test
    fun `a disruption is told in lines, and a headline alone is enough`() {
        val alerts = """[{"headerText":"Line closed","descriptionText":" First line \r\n\n\n\nSecond\tline "},
            {"headerText":"Slow","descriptionText":"Slow"},{"descriptionText":"no headline"},7]"""
        assertEquals(
            listOf(BackendTransitNotice("Line closed", "First line\n\nSecond line"), BackendTransitNotice("Slow")),
            readRide(leg(alerts = alerts), emptyList()).notices,
        )
        assertTrue(readRide(leg(alerts = """"none""""), emptyList()).notices.isEmpty())
    }

    @Test
    fun `later rides of the same line and way are told once and in order`() {
        val others = listOf(
            leg(departure = "2026-12-28T00:33:00Z"),
            leg(departure = "2026-12-28T00:18:00Z"),
            leg(departure = "2026-12-28T00:18:00Z"),
            leg(departure = "2026-12-27T23:48:00Z"),
            leg(departure = "2026-12-28T00:10:00Z", to = "Stop Z"),
            leg(departure = "2026-12-28T00:11:00Z", color = "00FF00"),
            leg(departure = "2026-12-28T00:48:00Z"),
            leg(departure = "2026-12-28T01:03:00Z"),
        )
        assertEquals(
            listOf("2026-12-28T00:18:00Z", "2026-12-28T00:33:00Z", "2026-12-28T00:48:00Z"),
            readRide(leg(), others).laterDepartures,
        )
    }

    private fun leg(
        departure: String = "2026-12-28T00:03:00Z",
        to: String = "Stop B",
        color: String = "0072BC",
        realTime: Boolean = true,
        alerts: String = "[]",
    ) = Json.parseToJsonElement(
        """{"mode":"SUBURBAN","realTime":$realTime,"routeShortName":"SL","routeColor":"$color","agencyName":"Synthetic Railway",
            "from":{"name":"Stop A","tz":"Asia/Tokyo","departure":"$departure","scheduledDeparture":"2026-12-28T00:00:00Z","track":"4","scheduledTrack":"3"},
            "to":{"name":"$to","tz":"Asia/Tokyo","arrival":"2026-12-28T00:20:00Z","scheduledArrival":"2026-12-28T00:18:00Z","scheduledTrack":"7"},
            "intermediateStops":[{"name":"Stop M","arrival":"2026-12-28T00:09:00Z","departure":"2026-12-28T00:10:00Z",
            "scheduledArrival":"2026-12-28T00:07:00Z","scheduledDeparture":"2026-12-28T00:08:00Z","track":"2"},{}],"alerts":$alerts}""",
    ).jsonObject
}
