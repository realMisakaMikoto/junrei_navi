package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a ride says about itself: whether it is on time, where it stops and what comes after it. */
class RideStandingTest {
    private val fixtures = NavigationFixtures
    private val now = Instant.parse("2026-12-28T08:00:00+09:00")
    private val ride = TransitLegDetails(
        vehicleMode = "TRAIN", line = "合成线", realtime = true,
        departureTime = at("08:40"), scheduledDepartureTime = at("08:37"), departureTimeZone = "Asia/Tokyo",
        arrivalTime = at("08:58"), scheduledArrivalTime = at("08:58"), arrivalTimeZone = "Asia/Tokyo",
    )

    @Test
    fun `a ride that is followed says how late it is where the user is`() {
        assertEquals(RideStanding("晚点 3 分，原定 08:37", isTrouble = true), ride.standing(now))
        assertEquals("on board only the arrival counts", RideStanding("准点"), ride.standing(now, isOnBoard = true))
        assertEquals(RideStanding("提早 2 分，原定 08:42", isTrouble = true), ride.copy(scheduledDepartureTime = at("08:42")).standing(now))
        assertEquals("seconds are no delay", RideStanding("准点"), ride.copy(departureTime = "2026-12-28T08:37:20+09:00").standing(now))
    }

    @Test
    fun `nobody claims that a ride is on time that nobody follows`() {
        assertNull(ride.copy(realtime = false).standing(now))
        assertEquals("followed, but with no plan to compare", RideStanding("实时"), ride.copy(scheduledDepartureTime = null).standing(now))
        assertEquals(RideStanding("实时"), ride.copy(departureTime = "08:40").standing(now))
    }

    @Test
    fun `a train due before midnight says the day it was due`() {
        val late = ride.copy(departureTime = "2026-12-29T00:05:00+09:00", scheduledDepartureTime = "2026-12-28T23:55:00+09:00")
        assertEquals("晚点 10 分，原定 今天 23:55", late.standing(now)?.words)
    }

    @Test
    fun `every stop on the way has its time, its platform and its delay`() {
        val stops = listOf(
            RideStop("一站", departureTime = at("08:45"), scheduledDepartureTime = at("08:42"), platform = "2"),
            RideStop("二站", arrivalTime = "2026-12-27T23:50:00Z", scheduledArrivalTime = "2026-12-27T23:50:00Z"),
            RideStop("三站"),
            RideStop(" "),
        )
        assertEquals(
            listOf(
                PassedStop("一站", "08:45", "晚 3 分 · 站台 2", isOffPlan = true),
                PassedStop("二站", "08:50", null, isOffPlan = false),
                PassedStop("三站", null, null, isOffPlan = false),
            ),
            ride.copy(intermediateStops = stops).passedStops(now),
        )
        val planned = ride.copy(intermediateStops = stops, realtime = false).passedStops(now)
        assertEquals("nobody follows it", "站台 2", planned.first().details)
        val early = stops.take(1).map { it.copy(scheduledDepartureTime = at("08:46")) }
        assertEquals("早 1 分 · 站台 2", ride.copy(intermediateStops = early).passedStops(now).single().details)
    }

    @Test
    fun `the next rides of the line are told in one line`() {
        assertEquals("之后还有 08:55、09:10", ride.copy(laterDepartures = listOf(at("08:55"), at("09:10"))).laterInWords(now))
        assertEquals("之后还有 明天 06:10", ride.copy(laterDepartures = listOf("2026-12-29T06:10:00+09:00")).laterInWords(now))
        assertNull(ride.laterInWords(now))
    }

    @Test
    fun `a notice says when it was written`() {
        val notice = RideNotice("合成线停运", updatedAt = "2026-12-27T22:52:00Z")
        assertEquals("07:52 更新", notice.updatedInWords("Asia/Tokyo", now))
        assertEquals("昨天 21:00 更新", notice.copy(updatedAt = "2026-12-27T12:00:00Z").updatedInWords("Asia/Tokyo", now))
        assertNull(notice.copy(updatedAt = null).updatedInWords("Asia/Tokyo", now))
        assertNull(notice.copy(updatedAt = "just now").updatedInWords("Asia/Tokyo", now))
    }

    @Test
    fun `the wait at a stop is what the walk between two rides leaves`() {
        val first = fixtures.ride(TransitLegDetails("BUS", arrivalTime = at("08:20")))
        val second = fixtures.ride(ride)
        val legs = listOf(fixtures.walk(1.0, 300.0), first, fixtures.walk(1.0, 240.0), second)
        assertEquals("20 minutes less 4 on foot", 16 * 60.0, legs.waitBefore(3) ?: 0.0, 0.1)
        assertNull("before the first ride one leaves in time", legs.waitBefore(1))
        assertNull("a walk does not wait", legs.waitBefore(2))
        val rushed = listOf(first, fixtures.walk(1.0, 19.5 * 60), second)
        assertNull("half a minute is no wait", rushed.waitBefore(2))
    }

    @Test
    fun `a part of the trip begins and ends with its walks`() {
        val trip = fixtures.transitPlan(fixtures.walk(1.0, 600.0), fixtures.ride(ride), fixtures.walk(1.0, 120.0, to = fixtures.a))
        val section = groupTransitJourneySections(trip.legs).single()
        assertEquals(RideTimes("08:30", "09:00"), section.times(now))
        val onFoot = groupTransitJourneySections(fixtures.transitPlan(fixtures.walk(to = fixtures.a)).legs).single()
        assertEquals(RideTimes(null, null), onFoot.times(now))
        val untimed = fixtures.transitPlan(fixtures.walk(1.0, 600.0), fixtures.ride(ride.copy(departureTime = "08:40")), fixtures.walk(to = fixtures.a))
        assertNull("nobody can tell what is ten minutes before that", groupTransitJourneySections(untimed.legs).single().times(now).departure)
    }

    @Test
    fun `the trip in short leaves out what is no way`() {
        val trip = fixtures.transitPlan(
            fixtures.walk(1.0, 300.0), fixtures.walk(1.0, 60.0), fixtures.ride(ride), fixtures.walk(0.0, 0.0), fixtures.ride(ride),
            fixtures.taxi(1.0, 900.0, to = fixtures.a),
        )
        assertEquals(listOf(360.0, 1.0, 1.0, 900.0), trip.wayInShort().map { it.durationSeconds })
        assertTrue(trip.wayInShort().first().transit == null)
        assertFalse(trip.wayInShort().any { it.durationSeconds == 0.0 })
    }

    @Test
    fun `departures are sorted and deduplicated across midnight in station time`() {
        val example = ride.copy(departureTime = at("23:55"), laterDepartures = listOf(
            "2026-12-28T15:12:00Z", "invalid", at("23:56"), at("22:00"), "2026-12-29T00:12:00+09:00",
        ))
        val board = example.departures()
        assertEquals(listOf("23:55", "23:56", "00:12"), board.map { CLOCK.format(it) })
        assertEquals(29, board.last().dayOfMonth)
    }

    @Test
    fun `an untimed mainland bus queries from the station day without turning service hours into departures`() {
        val bus = TransitLegDetails("BUS", line = "805路", departureStop = "九江路浙江中路", arrivalStop = "新北门",
            firstDeparture = "07:30", lastDeparture = "19:00")
        assertTrue(bus.canQueryDepartures())
        assertFalse(bus.copy(arrivalStop = null).canQueryDepartures())
        assertTrue(bus.departures().isEmpty())
        val midnight = Instant.parse("2026-12-28T16:01:00Z")
        listOf(MapProvider.AMAP, MapProvider.BAIDU).forEach {
            assertEquals(29, bus.boardDay(midnight, it).dayOfMonth)
        }
    }

    private fun at(clock: String) = "2026-12-28T$clock:00+09:00"
}
