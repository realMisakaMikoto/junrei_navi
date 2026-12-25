package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.routing.TransitRideUnavailableException
import cn.anitabi.navigator.core.routing.formatTransitDepartureTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerFormattingTest {
    @Test
    fun `transit UTC timestamps use the stop time zone`() {
        fun departure(time: String, zone: String?) =
            TransitLegDetails("TRAIN", departureTime = time, departureTimeZone = zone).times(Instant.parse("2026-07-30T00:00:00Z")).departure

        assertEquals("09:01", departure("2026-07-30T00:01:00Z", "Asia/Tokyo"))
        assertEquals("00:01", departure("2026-07-30T00:01:00Z", null))
        assertEquals("a text that is no moment is shown as it came", "soon", departure("soon", "Asia/Tokyo"))
    }

    @Test
    fun `a ride without a timetable shows only how long it takes`() {
        val now = Instant.parse("2026-07-29T23:00:00Z")
        val timed = TransitLegDetails(
            vehicleMode = "TRAIN",
            departureTime = "2026-07-30T00:01:00Z",
            arrivalTime = "2026-07-30T00:31:00Z",
            departureTimeZone = "Asia/Tokyo",
            arrivalTimeZone = "Asia/Tokyo",
        )
        assertEquals("09:01 → 09:31 · 30 分", formatRideTime(timed, 1_800.0, now))
        assertEquals("09:01 出发 · 30 分", formatRideTime(timed.copy(arrivalTime = null), 1_800.0, now))
        assertEquals("09:31 到达 · 30 分", formatRideTime(timed.copy(departureTime = null), 1_800.0, now))
        assertEquals("1 小时 30 分", formatRideTime(TransitLegDetails(vehicleMode = "SUBWAY"), 5_400.0, now))
    }

    @Test
    fun `the way by timetable lasts from leaving to arriving`() {
        val place = PilgrimagePoint("a", "Place", GeoPoint(35.0, 139.0))
        val plan = TourPlan(
            id = "TEST_ONLY",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = listOf(place),
            orderedPoints = listOf(place),
            legs = emptyList(),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            // Counts the stay at the last place as well.
            estimatedDurationSeconds = 134 * 60.0,
            attribution = emptyList(),
            departureTime = "2026-12-23T10:00:00+09:00",
            arrivalTime = "2026-12-23T11:59:00+09:00",
        )
        assertEquals(119, plan.wayMinutes())
        assertEquals(134, plan.copy(arrivalTime = null).wayMinutes())
        assertEquals(134, plan.copy(mode = TravelMode.WALK).wayMinutes())
    }

    @Test
    fun `only walking and cycling routes of Google are in beta`() {
        assertEquals(setOf(TravelMode.WALK, TravelMode.BIKE), TravelMode.entries.filter(::isGoogleRouteInBeta).toSet())
    }

    @Test
    fun `transit schedule labels follow Google Maps time semantics`() {
        val today = LocalDate.of(2026, 7, 31)
        val now = today.atTime(12, 36, 40)

        assertEquals(
            "现在出发",
            transitScheduleLabel(TransitTimeMode.NOW, today, LocalTime.of(12, 36), now),
        )
        assertEquals(
            "今天 12:36 出发",
            transitScheduleLabel(TransitTimeMode.DEPART_AT, today, LocalTime.of(12, 36), now),
        )
        assertEquals(
            "明天 09:00 前到达",
            transitScheduleLabel(TransitTimeMode.ARRIVE_BY, today.plusDays(1), LocalTime.of(9, 0), now),
        )
        assertEquals(
            "8月2日 09:00 前到达",
            transitScheduleLabel(TransitTimeMode.ARRIVE_BY, today.plusDays(2), LocalTime.of(9, 0), now),
        )
    }

    @Test
    fun `a chosen time that has passed says so`() {
        val today = LocalDate.of(2026, 7, 31)
        val now = today.atTime(12, 36)

        assertEquals("今天 12:35 出发 · 已过", transitScheduleLabel(TransitTimeMode.DEPART_AT, today, LocalTime.of(12, 35), now))
        assertEquals(
            "昨天 18:00 前到达 · 已过",
            transitScheduleLabel(TransitTimeMode.ARRIVE_BY, today.minusDays(1), LocalTime.of(18, 0), now),
        )
    }

    @Test
    fun `transit preference labels are concise`() {
        assertEquals("最佳路线", transitPreferenceLabel(TransitRoutingPreference.RECOMMENDED))
        assertEquals("少步行", transitPreferenceLabel(TransitRoutingPreference.LESS_WALKING))
        assertEquals("少换乘", transitPreferenceLabel(TransitRoutingPreference.FEWER_TRANSFERS))
    }

    @Test
    fun `empty transit mode set displays all four Google travel modes`() {
        assertEquals(allTransitTravelModes.toSet(), selectedTransitTravelModes(emptySet()))
        assertEquals("全部方式", transitTravelModesLabel(emptySet()))
        assertEquals(
            "最佳路线 · 全部方式",
            transitOptionsSummaryLabel(TransitRoutingPreference.RECOMMENDED, emptySet()),
        )
    }

    @Test
    fun `transit mode toggle normalizes all selected modes back to empty`() {
        val withoutBus = toggledTransitTravelModes(emptySet(), TransitTravelMode.BUS)

        assertEquals(
            setOf(TransitTravelMode.SUBWAY, TransitTravelMode.TRAIN, TransitTravelMode.LIGHT_RAIL),
            withoutBus,
        )
        assertEquals(emptySet<TransitTravelMode>(), toggledTransitTravelModes(withoutBus, TransitTravelMode.BUS))
    }

    @Test
    fun `transit mode toggle keeps at least one selected`() {
        val busOnly = setOf(TransitTravelMode.BUS)

        assertEquals(busOnly, toggledTransitTravelModes(busOnly, TransitTravelMode.BUS))
        assertEquals(
            "公交、火车",
            transitTravelModesLabel(setOf(TransitTravelMode.TRAIN, TransitTravelMode.BUS)),
        )
    }

    @Test
    fun `now transit anchor is captured when planning starts`() {
        val now = ZonedDateTime.of(2026, 7, 31, 12, 36, 47, 123_000_000, ZoneId.of("Asia/Shanghai"))

        assertEquals(
            now,
            resolveTransitAnchor(
                mode = TransitTimeMode.NOW,
                date = LocalDate.of(1970, 1, 1),
                time = LocalTime.MIDNIGHT,
                now = now,
            ),
        )
    }

    @Test
    fun `current transit planning time preserves seconds`() {
        val instant = java.time.Instant.parse("2026-07-31T04:36:47.123Z")
        val clock = java.time.Clock.fixed(instant, ZoneId.of("Asia/Shanghai"))

        assertEquals(
            ZonedDateTime.of(2026, 7, 31, 12, 36, 47, 123_000_000, ZoneId.of("Asia/Shanghai")),
            currentTransitPlanningTime(clock),
        )
    }

    @Test
    fun `a departure time is sent in whole seconds`() {
        // Android clocks read microseconds, and Transitous takes a six-digit fraction for another day.
        assertEquals(
            "2026-12-17T01:09:12+09:00",
            formatTransitDepartureTime(java.time.OffsetDateTime.parse("2026-12-17T01:09:12.123456+09:00")),
        )
    }

    @Test
    fun `walking-only result is never passed off as transit`() {
        val message = plannerFailureMessage(TransitRideUnavailableException())

        assertTrue(message.contains("不会把全程步行当作公交"))
        assertTrue(message.contains("没有收录"))
    }

    @Test
    fun `scheduled transit anchor accepts recent history and rejects outside the Google window`() {
        val now = ZonedDateTime.of(2026, 7, 31, 12, 36, 0, 0, ZoneId.of("Asia/Shanghai"))

        assertEquals(
            now.minusMinutes(36),
            resolveTransitAnchor(TransitTimeMode.DEPART_AT, now.toLocalDate(), LocalTime.NOON, now),
        )
        assertThrows(InvalidTransitScheduleException::class.java) {
            val tooOld = now.minusDays(7).minusMinutes(1)
            resolveTransitAnchor(TransitTimeMode.DEPART_AT, tooOld.toLocalDate(), tooOld.toLocalTime(), now)
        }
        assertThrows(InvalidTransitScheduleException::class.java) {
            resolveTransitAnchor(
                TransitTimeMode.ARRIVE_BY,
                now.toLocalDate().plusDays(101),
                LocalTime.NOON,
                now,
            )
        }
    }

    @Test
    fun `one hundred day transit boundary is compared as an instant across daylight saving`() {
        val zone = ZoneId.of("America/Los_Angeles")
        val now = ZonedDateTime.of(2026, 3, 7, 12, 0, 0, 0, zone)
        val boundary = now.toInstant().plusSeconds(100L * 24 * 60 * 60).atZone(zone)

        assertEquals(
            boundary,
            resolveTransitAnchor(
                TransitTimeMode.DEPART_AT,
                boundary.toLocalDate(),
                boundary.toLocalTime(),
                now,
            ),
        )
        assertThrows(InvalidTransitScheduleException::class.java) {
            val tooLate = boundary.plusMinutes(1)
            resolveTransitAnchor(
                TransitTimeMode.ARRIVE_BY,
                tooLate.toLocalDate(),
                tooLate.toLocalTime(),
                now,
            )
        }
    }
}
