package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** At half past one in the morning the card said seven hours to Kyoto, and not that the first train leaves at six. */
class RideWaitTest {
    private val fixtures = NavigationFixtures
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val atHome = PlaceClock(tokyo) { tokyo }
    private val night = Instant.parse("2026-12-26T16:16:00Z") // 01:16 in Japan
    private val ohmi = TransitLegDetails("RAIL", "近江铁道", departureTime = "2026-12-27T05:52:00+09:00", arrivalTime = "2026-12-27T06:10:00+09:00")
    private val biwako = TransitLegDetails("RAIL", "琵琶湖线", departureTime = "2026-12-27T06:30:00+09:00", arrivalTime = "2026-12-27T07:20:00+09:00")
    private val toKyoto = fixtures.transitPlan(
        fixtures.walk(1_000.0, 1_020.0), fixtures.ride(ohmi, 8_000.0), fixtures.walk(200.0, 300.0), fixtures.ride(biwako, 60_000.0),
        fixtures.walk(300.0, 240.0, to = fixtures.a),
    )

    private fun onTheWay(plan: TourPlan = toKyoto, legIndex: Int = 0): NavigationRuntimeState =
        fixtures.running(plan, NavigationState.NAVIGATING, legIndex)
            .copy(remainingDistanceMeters = plan.legs.drop(legIndex).sumOf { it.distanceMeters })

    @Test
    fun `the card says when the train leaves, when to set out, and how much of the time is waiting`() {
        val wait = requireNotNull(rideWait(toKyoto, onTheWay(), night))
        assertEquals(ohmi, wait.ride)
        assertEquals("17 minutes on foot and 5 in the station", "05:52 发车，最晚 05:30 动身", wait.inWords(atHome, night))
        // Until 05:52 without the walk, and 15 minutes at the change without the way to the other platform.
        assertEquals(Duration.ofMinutes(276 - 17 + 15), wait.waitingWorthTelling)
    }

    @Test
    fun `the evening before, the times say their day`() {
        val evening = Instant.parse("2026-12-26T13:00:00Z")
        assertEquals("明天 05:52 发车，最晚 05:30 动身", requireNotNull(rideWait(toKyoto, onTheWay(), evening)).inWords(atHome, evening))
    }

    @Test
    fun `without time to spare only the departure is told`() {
        val late = Instant.parse("2026-12-26T20:31:00Z") // 05:31
        val wait = requireNotNull(rideWait(toKyoto, onTheWay(), late))
        assertEquals("05:52 发车，还有 21 分钟", wait.inWords(atHome, late))
        assertEquals("05:52 发车，还有不到 1 分钟", wait.inWords(atHome, Instant.parse("2026-12-26T20:51:30Z")))
        assertEquals("an hour ahead the clock is enough", "05:52 发车", wait.inWords(atHome, Instant.parse("2026-12-26T19:52:00Z")))
        val direct = fixtures.transitPlan(fixtures.walk(1_000.0, 1_020.0), fixtures.ride(ohmi, 8_000.0), fixtures.walk(to = fixtures.a))
        assertNull("four minutes at the platform are no news", requireNotNull(rideWait(direct, onTheWay(direct), late)).waitingWorthTelling)
    }

    @Test
    fun `at the station only the departure is told, until the train leaves`() {
        val atTheStation = onTheWay(legIndex = 1)
        val wait = requireNotNull(rideWait(toKyoto, atTheStation, night))
        assertEquals("05:52 发车", wait.inWords(atHome, night))
        assertNull(rideWait(toKyoto, atTheStation, Instant.parse("2026-12-26T20:52:00Z")))
        assertNull("aboard already", rideWait(toKyoto, atTheStation.copy(boarding = Boarding.ABOARD), night))
        assertNull(rideWait(toKyoto, atTheStation.copy(isOnEarlierRide = true), night))
    }

    @Test
    fun `at a change the next ride is the one that counts`() {
        val changing = requireNotNull(rideWait(toKyoto, onTheWay(legIndex = 2), Instant.parse("2026-12-26T21:10:00Z")))
        assertEquals(biwako, changing.ride)
        assertEquals(Duration.ofMinutes(15), changing.waiting)
    }

    @Test
    fun `nothing is said where nobody knows or nothing is to come`() {
        fun planWith(ride: TransitLegDetails) = fixtures.transitPlan(fixtures.walk(), fixtures.ride(ride), fixtures.walk(to = fixtures.a))
        listOf(ohmi.copy(departureTime = null), ohmi.copy(cancelled = true), ohmi.copy(departureTime = "soon")).forEach { ride ->
            val plan = planWith(ride)
            assertNull("$ride", rideWait(plan, onTheWay(plan), night))
        }
        assertNull("the last walk", rideWait(toKyoto, onTheWay(legIndex = 4), night))
        assertNull("it has left", rideWait(toKyoto, onTheWay(), Instant.parse("2026-12-26T21:00:00Z")))
        assertNull("not under way", rideWait(toKyoto, onTheWay().copy(isRunning = false), night))
        val onFoot = fixtures.plan()
        assertNull(rideWait(onFoot, onTheWay(onFoot), night))
    }

    @Test
    fun `the clock is the one of the places`() {
        val phoneInChina = PlaceClock(tokyo) { ZoneId.of("Asia/Shanghai") }
        assertEquals("05:52 发车，最晚 05:30 动身", requireNotNull(rideWait(toKyoto, onTheWay(), night)).inWords(phoneInChina, night))
    }
}
