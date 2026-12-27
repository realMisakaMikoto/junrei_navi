package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** AMap has no timetable for metros and buses, so the app works out about when the user is where. */
class EstimatedTimesTest {
    private val fixtures = NavigationFixtures
    private val now = Instant.parse("2026-12-28T01:00:00Z")
    private val metro = TransitLegDetails(
        "SUBWAY", line = "1号线", departureStop = "钟楼", arrivalStop = "公园", intermediateStops = listOf(RideStop("一站"), RideStop("二站")),
        firstDeparture = "05:12", lastDeparture = "23:48",
    )
    private val train = TransitLegDetails(
        "TRAIN", line = "T7028", scheduledDepartureTime = "2026-12-28T20:00:00+08:00", scheduledArrivalTime = "2026-12-29T00:35:00+08:00",
        departureTimeZone = "Asia/Shanghai", arrivalTimeZone = "Asia/Shanghai",
        intermediateStops = listOf(RideStop("苏州", scheduledArrivalTime = "2026-12-28T20:25:00+08:00")),
    )
    private val toA = listOf(fixtures.walk(300.0, 240.0), fixtures.ride(metro, seconds = 1_260.0), fixtures.walk(100.0, 60.0, to = fixtures.a))
    private val toB = listOf(fixtures.ride(metro, seconds = 600.0), fixtures.walk(100.0, 60.0, to = fixtures.b))

    @Test
    fun `a ride without a timetable says about when it is at its stops`() {
        val section = sections(trip("11:22", toA + toB)).first()
        val begins = starts(trip("11:22", toA + toB)).first()
        assertEquals(RideTimes("约 10:30", "约 10:56"), section.times(now, begins))
        val estimate = requireNotNull(section.rows(trip("11:22", toA + toB)).estimates(begins)[1])
        assertEquals(RideTimes("约 10:34", "约 10:55"), estimate.inWords(now))
        assertEquals(listOf("约 10:41", "约 10:48"), metro.passedStops(now, estimate).map(PassedStop::time))
        assertEquals("the trip itself keeps the clock of its places", "10:30 → 11:22", trip("11:22", toA + toB).times(now).line())
    }

    @Test
    fun `the next part begins after the stay`() {
        // 26 minutes there, 15 to look around and 11 on to the next place.
        assertEquals(listOf("10:30", "11:11"), clocks(trip("11:22", toA + toB)))
        assertEquals("the stays are off by less than a glance", listOf("10:30", "11:11"), clocks(trip("11:20", toA + toB)))
    }

    @Test
    fun `nothing is worked out where a timetable is known, or the trip has changed since`() {
        val none = listOf(null, null)
        assertEquals("the later places were changed on the way", none, starts(trip("13:40", toA + toB)))
        assertEquals(none, starts(trip("11:22", toA + toB).copy(mapProvider = MapProvider.GOOGLE)))
        assertEquals(none, starts(trip("11:22", toA + toB).copy(departureTime = null)))
        val timed = fixtures.ride(metro.copy(departureTime = "2026-12-28T10:34:00+08:00"), seconds = 1_260.0)
        assertEquals(none, starts(trip("11:22", listOf(toA[0], timed, toA[2]) + toB)))
    }

    @Test
    fun `nobody knows the hour from the first train on`() {
        val byTrain = listOf(toA[0], fixtures.ride(metro, seconds = 600.0), fixtures.ride(train, seconds = 16_500.0), toA[1], toA[2])
        val plan = trip("16:59", byTrain + toB)
        val begins = starts(plan)
        assertEquals(listOf("10:30", null), clocks(plan))
        val section = sections(plan).first()
        val estimates = section.rows(plan).estimates(begins.first())
        assertEquals(listOf(null, "约 10:34", null, null, null), estimates.map { it?.inWords(now)?.departure })
        assertEquals(RideTimes("约 10:30", null), section.times(now, begins.first()))
    }

    @Test
    fun `an example train has the times of its timetable, but only beside its stops`() {
        assertEquals(RideTimes("20:00", "明天 00:35"), train.timesAtStops(now))
        assertEquals(RideTimes(null, null), train.times(now))
        assertEquals(listOf("20:25"), train.passedStops(now).map(PassedStop::time))
        assertNull("nothing to be late for", train.standing(now))
        val known = metro.copy(departureTime = "2026-12-28T10:34:00+08:00", departureTimeZone = "Asia/Shanghai")
        assertEquals(RideTimes("10:34", null), known.timesAtStops(now))
    }

    @Test
    fun `the first and the last ride are told as far as they are known`() {
        assertEquals("首班 05:12 · 末班 23:48", metro.hoursInWords())
        assertEquals("末班 23:48", metro.copy(firstDeparture = null).hoursInWords())
        assertNull(train.hoursInWords())
    }

    private fun trip(arrival: String, legs: List<TourLeg>): TourPlan = fixtures.transitPlan(*legs.toTypedArray()).copy(
        mapProvider = MapProvider.AMAP, departureTime = "2026-12-28T02:30:00Z", arrivalTime = "2026-12-28T$arrival:00+08:00", dwellMinutes = 15,
    )

    private fun sections(plan: TourPlan) = groupTransitJourneySections(plan.legs)

    private fun starts(plan: TourPlan) = plan.estimatedStarts(sections(plan))

    private fun clocks(plan: TourPlan) = starts(plan).map { it?.withZoneSameInstant(ZoneId.of("Asia/Shanghai"))?.let(CLOCK::format) }
}
