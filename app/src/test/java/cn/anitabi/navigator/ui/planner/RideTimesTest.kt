package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A ride can leave days ahead or arrive on another day, and a bare time is taken for today. */
class RideTimesTest {
    private val saturdayMorning = Instant.parse("2026-12-19T09:00:00+09:00")

    @Test
    fun `a ride of today says no day`() {
        assertEquals("10:12 → 10:50", line("2026-12-19T10:12:00+09:00", "2026-12-19T10:50:00+09:00"))
        assertEquals("one that has left says none either", "08:12 → 09:50", line("2026-12-19T08:12:00+09:00", "2026-12-19T09:50:00+09:00"))
    }

    @Test
    fun `a bus that runs again on monday says so, once`() {
        assertEquals("12月21日 10:12 → 10:50", line("2026-12-21T10:12:00+09:00", "2026-12-21T10:50:00+09:00"))
        assertEquals("明天 10:12 出发", line("2026-12-20T10:12:00+09:00", null))
        assertEquals("2027年1月3日 10:12 出发", line("2027-01-03T10:12:00+09:00", null))
    }

    @Test
    fun `a ride through the night says on which day it arrives`() {
        assertEquals("21:40 → 明天 08:15", line("2026-12-19T21:40:00+09:00", "2026-12-20T08:15:00+09:00"))
        assertEquals("昨天 21:40 → 今天 09:15", line("2026-12-18T21:40:00+09:00", "2026-12-19T09:15:00+09:00"))
        assertEquals("明天 09:15 到达", line(null, "2026-12-20T09:15:00+09:00"))
        assertEquals("12月21日 23:40 → 12月22日 06:15", line("2026-12-21T23:40:00+09:00", "2026-12-22T06:15:00+09:00"))
    }

    @Test
    fun `the day is the one at the stop, whichever the phone or the service has`() {
        val nightInTokyo = Instant.parse("2026-12-19T15:30:00Z")
        assertEquals("the 20th has begun in Tokyo", "05:10", inUtc("2026-12-19T20:10:00Z").times(nightInTokyo).departure)
        assertEquals("昨天 23:50", inUtc("2026-12-19T14:50:00Z").times(nightInTokyo).departure)

        val overTheBorder = TransitLegDetails(
            "TRAIN",
            departureTime = "2026-12-19T22:30:00Z", departureTimeZone = "Europe/Warsaw",
            arrivalTime = "2026-12-19T23:10:00Z", arrivalTimeZone = "Europe/Vilnius",
        )
        assertEquals("23:30 → 明天 01:10", overTheBorder.times(Instant.parse("2026-12-19T12:00:00Z")).line())
    }

    @Test
    fun `what is no moment is shown as it came`() {
        assertEquals("09:00 → 09:20", line("09:00", "09:20"))
        assertEquals("09:00 → 明天 09:20", line("09:00", "2026-12-20T09:20:00+09:00"))
        assertNull(line(null, null))
    }

    @Test
    fun `the whole trip says its own times, and those of its rides where it names none`() {
        val first = inUtc("2026-12-21T01:12:00Z")
        val last = TransitLegDetails("BUS", arrivalTime = "2026-12-21T16:05:00Z", arrivalTimeZone = "Asia/Tokyo")
        val trip = with(NavigationFixtures) { transitPlan(walk(), ride(first), ride(last), walk(to = a)) }

        assertEquals("12月21日 10:12 → 12月22日 01:05", trip.times(saturdayMorning).line())
        val timed = trip.copy(departureTime = "2026-12-21T01:03:00Z", arrivalTime = "2026-12-21T16:12:00Z")
        assertEquals("by the clocks of its stops", "12月21日 10:03 → 12月22日 01:12", timed.times(saturdayMorning).line())
    }

    private fun line(departure: String?, arrival: String?): String? =
        TransitLegDetails("BUS", departureTime = departure, arrivalTime = arrival).times(saturdayMorning).line()

    private fun inUtc(departure: String) = TransitLegDetails("BUS", departureTime = departure, departureTimeZone = "Asia/Tokyo")
}
