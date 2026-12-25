package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the card says at a place about the way to the next one. */
class NextPartTest {
    private val fixtures = NavigationFixtures
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val atHome = PlaceClock(tokyo) { tokyo }
    private val now = Instant.parse("2026-12-22T05:40:00Z")
    private val subway = TransitLegDetails(
        vehicleMode = "SUBWAY", line = "丸之内线", direction = "池袋", departureStop = "新宿站",
        departureTime = "2026-12-22T14:56:00+09:00", departureTimeZone = "Asia/Tokyo",
    )

    @Test
    fun `a short walk on a transit trip says how long and how far it is`() {
        assertEquals("步行 · 4 分 · 220 米", way(fixtures.walk(220.0, 230.0, to = fixtures.b)))
        assertEquals(
            "cut into pieces it is the same walk",
            "步行 · 4 分 · 220 米",
            way(fixtures.walk(120.0, 130.0), fixtures.walk(100.0, 100.0, to = fixtures.b)),
        )
    }

    @Test
    fun `a ride says its line, where to get on and when it leaves`() {
        assertEquals(
            "步行 5 分 · 地铁 丸之内线 · 从 新宿站 上车 · 14:56 发车",
            way(fixtures.walk(350.0, 290.0), fixtures.ride(subway), fixtures.walk(to = fixtures.b)),
        )
        assertEquals(
            "a station at the place itself needs no walk",
            "地铁 丸之内线 · 从 新宿站 上车 · 14:56 发车",
            way(fixtures.ride(subway), fixtures.walk(to = fixtures.b)),
        )
        val unnamed = TransitLegDetails(vehicleMode = "BUS")
        assertEquals("步行 1 分 · 公交", way(fixtures.walk(), fixtures.ride(unnamed), fixtures.walk(to = fixtures.b)))
    }

    @Test
    fun `a departure nobody can make any more is left out, since the way is planned again`() {
        val part = arrayOf(fixtures.walk(350.0, 290.0), fixtures.ride(subway), fixtures.walk(to = fixtures.b))
        val lastCall = Instant.parse("2026-12-22T05:51:10Z")

        assertEquals("步行 5 分 · 地铁 丸之内线 · 从 新宿站 上车 · 14:56 发车", way(*part, at = lastCall))
        assertEquals("步行 5 分 · 地铁 丸之内线 · 从 新宿站 上车", way(*part, at = lastCall.plusSeconds(1)))
        val cancelled = fixtures.ride(subway.copy(cancelled = true))
        assertEquals("地铁 丸之内线 · 从 新宿站 上车", way(cancelled, fixtures.walk(to = fixtures.b)))
    }

    @Test
    fun `a ride that does not run today any more says on which day it leaves`() {
        val firstOfTomorrow = fixtures.ride(subway.copy(departureTime = "2026-12-23T05:12:00+09:00"))
        assertEquals("地铁 丸之内线 · 从 新宿站 上车 · 明天 05:12 发车", way(firstOfTomorrow, fixtures.walk(to = fixtures.b)))
    }

    @Test
    fun `a phone on the time of home is told whose time the departure is`() {
        val phoneInChina = PlaceClock(tokyo) { ZoneId.of("Asia/Shanghai") }
        assertEquals(
            "地铁 丸之内线 · 从 新宿站 上车 · 当地时间 14:56 发车",
            way(fixtures.ride(subway), fixtures.walk(to = fixtures.b), clock = phoneInChina),
        )
    }

    @Test
    fun `a taxi is called one, on its own and on the way to a station`() {
        assertEquals("打车 · 10 分 · 2.1 公里", way(fixtures.taxi(2_100.0, 580.0, to = fixtures.b)))
        assertEquals(
            "打车 10 分 · 地铁 丸之内线 · 从 新宿站 上车 · 14:56 发车",
            way(fixtures.taxi(2_100.0, 580.0), fixtures.ride(subway), fixtures.walk(to = fixtures.b)),
        )
    }

    @Test
    fun `a ride of which nothing is known is not added to the walk`() {
        assertEquals("公交", way(fixtures.walk(350.0, 290.0), fixtures.ride(null), fixtures.ride(subway), fixtures.walk(to = fixtures.b)))
    }

    @Test
    fun `on the road the way is told as the trip travels`() {
        val drive = fixtures.plan(
            legs = listOf(fixtures.walk(to = fixtures.a), fixtures.walk(3_000.0, 400.0, to = fixtures.b)),
            mode = TravelMode.DRIVE,
        )
        assertEquals("驾车 · 7 分 · 3.0 公里", wayFrom(drive))
    }

    /** The way that follows the first place, made of [part]. */
    private fun way(vararg part: TourLeg, at: Instant = now, clock: PlaceClock = atHome): String =
        wayFrom(fixtures.transitPlan(fixtures.walk(to = fixtures.a), *part), at, clock)

    private fun wayFrom(plan: TourPlan, at: Instant = now, clock: PlaceClock = atHome): String =
        wayToNext(plan, requireNotNull(nextStop(plan, fixtures.running(plan, NavigationState.DWELLING))), clock, at)
}
