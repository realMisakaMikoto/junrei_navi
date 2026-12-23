package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The plan of a transit trip as it is listed before the trip begins: walks and rides, place by place. */
class TransitJourneyTest {
    private val fixtures = NavigationFixtures
    private val subway = fixtures.ride(TransitLegDetails("SUBWAY", line = "丸之内线", departureStop = "南站", arrivalStop = "北站"))
    private val bus = fixtures.ride(TransitLegDetails("BUS", line = "7", departureStop = "北站", arrivalStop = "东站"))

    @Test
    fun `a walk is one row that says where it leads`() {
        val trip = fixtures.transitPlan(
            walk(100.0, 80.0, "向北走"), walk(120.0, 160.0, "在便利店左转"), subway, walk(300.0, 240.0, "步行至 Stop A", to = fixtures.a),
        )
        val rows = rows(trip)

        assertEquals(listOf("步行到 南站", "丸之内线", "步行到 Stop A"), rows.map(JourneyRow::title))
        assertEquals("the whole walk, not its first turn", 220.0, rows[0].leg.distanceMeters, 0.1)
        assertEquals(240.0, rows[0].leg.durationSeconds, 0.1)
        assertEquals(listOf("向北走", "在便利店左转"), rows[0].directions)
        assertEquals("the title has said it", emptyList<String>(), rows[2].directions)
    }

    @Test
    fun `a taxi is met on the way and leads to the station`() {
        val trip = fixtures.transitPlan(fixtures.walk(), fixtures.taxi(), subway, fixtures.taxi(), fixtures.walk(to = fixtures.a))
        assertEquals(
            listOf("步行到 上车点", "打车到 南站", "丸之内线", "打车到 Stop A", "步行到 Stop A"),
            rows(trip).map(JourneyRow::title),
        )
    }

    @Test
    fun `a change of trains at the same spot is no walk`() {
        val here = fixtures.walk(meters = 0.0, seconds = 0.0)
        val trip = fixtures.transitPlan(here, subway, here, bus, fixtures.walk(meters = 0.0, seconds = 90.0, to = fixtures.a))
        assertEquals(
            "one that takes time is kept",
            listOf("丸之内线", "7", "步行到 Stop A"),
            rows(trip).map(JourneyRow::title),
        )
        val sameSpot = here.copy(destinationPointId = fixtures.a.id)
        val nowhere = fixtures.transitPlan(sameSpot)
        assertEquals("the place is where the last one was", listOf("步行到 Stop A"), rows(nowhere).map(JourneyRow::title))
        val toTheDoor = fixtures.transitPlan(fixtures.taxi(), sameSpot)
        assertEquals("the step before it leads to the place", listOf("打车到 Stop A"), rows(toTheDoor).map(JourneyRow::title))
    }

    @Test
    fun `the time to a place counts the wait between two rides`() {
        fun at(clock: String) = "2026-12-22T$clock:00+09:00"
        fun ride(from: String, to: String) =
            fixtures.ride(TransitLegDetails("BUS", departureTime = at(from), arrivalTime = at(to)), 1.0, 600.0)
        val timed = fixtures.transitPlan(
            fixtures.walk(1.0, 300.0), ride("14:00", "14:10"), fixtures.walk(1.0, 60.0), ride("14:25", "14:35"),
            fixtures.walk(1.0, 120.0, to = fixtures.a),
        )
        assertEquals("5 on foot, 35 until the second bus arrives, 2 on foot", 42 * 60.0, seconds(timed), 0.1)
        val untimed = fixtures.transitPlan(fixtures.walk(1.0, 300.0), subway, fixtures.walk(1.0, 120.0, to = fixtures.a))
        assertEquals("without a timetable the legs alone", 421.0, seconds(untimed), 0.1)
        assertEquals(60.0, seconds(fixtures.transitPlan(fixtures.walk(1.0, 60.0, to = fixtures.a))), 0.1)
    }

    @Test
    fun `a row can only be opened where it holds something back`() {
        val oneTurn = fixtures.transitPlan(walk(100.0, 80.0, "向北走"), subway)
        assertEquals(listOf(false, false), rows(oneTurn).map(JourneyRow::hasMore))
        val twoTurns = fixtures.transitPlan(walk(100.0, 80.0, "向北走"), walk(120.0, 160.0, "在便利店左转"), subway)
        assertEquals(listOf(true, false), rows(twoTurns).map(JourneyRow::hasMore))
        val withPlatform = fixtures.ride(requireNotNull(subway.transit).copy(departurePlatform = "2"))
        assertEquals(listOf(true), rows(fixtures.transitPlan(withPlatform)).map(JourneyRow::hasMore))
    }

    @Test
    fun `long names of stops and a long direction are there without opening the row`() {
        val far = TransitLegDetails("BUS", departureStop = "合成国际空港南航站楼前".repeat(3), arrivalStop = "合成新站前地下街入口".repeat(3))
        val trip = fixtures.transitPlan(walk(100.0, 80.0, "沿合成大街向北走到第二个路口再右转".repeat(4)), fixtures.ride(far))
        assertEquals(listOf(false, false), rows(trip).map(JourneyRow::hasMore))
    }

    @Test
    fun `a length nobody knows is left out`() {
        val walk = fixtures.walk(300.0, 240.0)
        val ride = fixtures.ride(subway.transit, 4_000.0, 840.0)
        assertEquals("600 米", fixtures.transitPlan(walk, ride, walk).walkInWords())
        assertNull("from station to station nobody walks", fixtures.transitPlan(ride).walkInWords())

        assertEquals("22 分 · 4.6 公里", length(walk, ride, walk))
        val somewhere = ride.copy(distanceMeters = 0.0)
        assertEquals("AMap leaves the length of a ride out now and then", "14 分", length(somewhere))
        assertEquals("the walks alone are not the way", "22 分", length(walk, somewhere, walk))
        assertEquals("the place is where the last one was", "1 分", length(fixtures.walk(0.0, 0.0)))

        assertEquals("约 4 分 · 300 米", walk.lengthInWords())
        assertEquals("约 2 分", walk.copy(distanceMeters = 0.0, durationSeconds = 90.0).lengthInWords())
    }

    @Test
    fun `a ride nobody describes is still a ride`() {
        val trip = fixtures.transitPlan(fixtures.walk(), fixtures.ride(null), fixtures.walk(to = fixtures.a))
        assertEquals(listOf("步行到 出发站", "公共交通", "步行到 Stop A"), rows(trip).map(JourneyRow::title))
    }

    @Test
    fun `a part is named by the place alone and has its number on the map`() {
        val a = PilgrimagePoint("a", "《合成作品》· 合成展望台", fixtures.a.coordinate)
        val legs = listOf(fixtures.walk(to = fixtures.a), subway, fixtures.walk(to = fixtures.b), bus, fixtures.walk())
        val trip = fixtures.transitPlan(*legs.toTypedArray()).copy(selectedPoints = listOf(fixtures.start, a, fixtures.b))
        val sections = groupTransitJourneySections(trip.legs)

        assertEquals(listOf("前往 合成展望台", "前往 Stop B", "回到起点"), sections.map { it.title(trip) })
        assertEquals("the start is the first", listOf(1, 2, 3), sections.map(trip::placeOf))
        assertEquals("步行到 合成展望台", sections[0].rows(trip).single().title)
        assertEquals("步行到 起点", sections[2].rows(trip).last().title)
    }

    private fun rows(trip: TourPlan): List<JourneyRow> = groupTransitJourneySections(trip.legs).single().rows(trip)

    private fun length(vararg legs: TourLeg): String =
        groupTransitJourneySections(fixtures.transitPlan(*legs).legs).single().lengthInWords()

    private fun seconds(trip: TourPlan): Double = groupTransitJourneySections(trip.legs).single().travelSeconds()

    private fun walk(meters: Double, seconds: Double, words: String, to: PilgrimagePoint? = null): TourLeg {
        val leg = fixtures.walk(meters, seconds, to)
        return leg.copy(steps = listOf(RouteStep(words, meters, seconds, leg.from)))
    }
}
