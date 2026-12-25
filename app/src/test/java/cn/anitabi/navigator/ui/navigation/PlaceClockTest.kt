package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.planner.RideTimes
import cn.anitabi.navigator.ui.planner.times
import cn.anitabi.navigator.ui.planner.timesTitle
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every time on the screen is by the clock of the places, also on a phone that keeps the time of home. */
class PlaceClockTest {
    private val fixtures = NavigationFixtures
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val moment = Instant.parse("2026-12-22T05:40:00Z")
    private val plan = fixtures.plan()

    @Test
    fun `a phone on the time of home shows the time of the places and says so`() {
        val clock = PlaceClock(tokyo) { shanghai }
        assertEquals(LocalTime.of(14, 40), clock.timeAt(moment).toLocalTime())
        assertTrue(clock.isElsewhere(moment))
        assertEquals("当地时间 14:40", clock.named("14:40", moment))
    }

    @Test
    fun `where both clocks show the same nobody has to say whose time it is`() {
        val seoul = PlaceClock(tokyo) { ZoneId.of("Asia/Seoul") }
        assertFalse(seoul.isElsewhere(moment))
        assertEquals("14:40", seoul.named("14:40", moment))

        val nobodyKnows = PlaceClock(null) { shanghai }
        assertEquals("the phone's clock is the best guess", LocalTime.of(13, 40), nobodyKnows.timeAt(moment).toLocalTime())
        assertFalse(nobodyKnows.isElsewhere(moment))
    }

    @Test
    fun `the zone is that of the place headed for`() {
        val classify: (GeoPoint) -> TerritoryRegion? = { point ->
            if (point == fixtures.b.coordinate) TerritoryRegion.HONG_KONG_SAR else TerritoryRegion.JAPAN
        }
        fun zone(state: NavigationState, legIndex: Int = 0) = placeZone(plan, fixtures.running(plan, state, legIndex), classify)

        assertEquals(tokyo, zone(NavigationState.NAVIGATING))
        assertEquals("at a place the next one counts", ZoneId.of("Asia/Hong_Kong"), zone(NavigationState.DWELLING))
        assertEquals(ZoneId.of("Asia/Hong_Kong"), zone(NavigationState.NAVIGATING, legIndex = 1))
    }

    @Test
    fun `where the region does not tell, the next ride does`() {
        fun zone(ride: TransitLegDetails): ZoneId? {
            val trip = fixtures.transitPlan(fixtures.walk(), fixtures.ride(ride), fixtures.walk(to = fixtures.a))
            return placeZone(trip, fixtures.running(trip, NavigationState.NAVIGATING)) { TerritoryRegion.OTHER }
        }
        assertEquals(ZoneId.of("Asia/Seoul"), zone(TransitLegDetails("BUS", arrivalTimeZone = "Asia/Seoul")))
        assertEquals(ZoneOffset.ofHours(9), zone(TransitLegDetails("BUS", departureTime = "2026-12-22T14:56:00+09:00")))
        assertNull("UTC says nothing about the place", zone(TransitLegDetails("BUS", departureTime = "2026-12-22T05:56:00Z")))
        assertNull(zone(TransitLegDetails("BUS", arrivalTimeZone = "Nowhere/At_all")))
        assertNull(placeZone(plan, fixtures.running(plan, NavigationState.NAVIGATING)) { null })
    }

    @Test
    fun `the preview of a trip says so where the phone shows another time than its rides`() {
        fun trip(ride: TransitLegDetails) =
            fixtures.transitPlan(fixtures.walk(), fixtures.ride(ride), fixtures.walk(to = fixtures.a)).withRideZones(tokyo)
        val timed = trip(TransitLegDetails("BUS", departureTime = "2026-12-22T05:56:00Z", arrivalTime = "2026-12-22T06:10:00Z"))

        assertEquals("公交路线 · 当地时间", timed.timesTitle(shanghai))
        assertEquals("公交路线", timed.timesTitle(tokyo))
        assertEquals("no time stands under it", "公交路线", trip(TransitLegDetails("BUS")).timesTitle(shanghai))
    }

    @Test
    fun `the preview says so too where only the whole trip has times, not its rides`() {
        val trip = fixtures.transitPlan(fixtures.walk(), fixtures.ride(TransitLegDetails("BUS")), fixtures.walk(to = fixtures.a))
            .copy(departureTime = "2026-12-22T14:00:00+08:00", arrivalTime = "2026-12-22T14:24:00+08:00")

        assertEquals("14:00 → 14:24", trip.times(moment).line())
        assertEquals("公交路线 · 当地时间", trip.timesTitle(tokyo))
        assertEquals("公交路线", trip.timesTitle(shanghai))
    }

    @Test
    fun `a ride whose times come without a zone gets the one of the places`() {
        val inUtc = TransitLegDetails("BUS", departureTime = "2026-12-22T05:56:00Z", arrivalTime = "2026-12-22T06:10:00Z")
        val trip = fixtures.transitPlan(fixtures.walk(), fixtures.ride(inUtc), fixtures.walk(to = fixtures.a))
        val ride = requireNotNull(trip.withRideZones(tokyo).legs[1].transit)

        assertEquals(RideTimes("14:56", "15:10"), ride.times(moment))
        assertSame("nobody knows the zone", trip, trip.withRideZones(null))
        val abroad = trip.withRideZones(ZoneId.of("Asia/Seoul"))
        assertSame("a ride keeps the zone it came with", abroad, abroad.withRideZones(tokyo))

        val byItsOffset = inUtc.copy(departureTime = "2026-12-22T14:56:00+09:00", arrivalTime = "2026-12-22T15:10:00+09:00")
        val timed = fixtures.transitPlan(fixtures.walk(), fixtures.ride(byItsOffset), fixtures.walk(to = fixtures.a))
        assertSame("the offset says the hour of the place already", timed, timed.withRideZones(shanghai))
    }
}
