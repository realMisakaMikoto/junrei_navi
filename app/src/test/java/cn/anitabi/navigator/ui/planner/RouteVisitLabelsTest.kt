package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.ui.map.firstStopNumber
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class RouteVisitLabelsTest {
    private val fixtures = NavigationFixtures
    private val origin = fixtures.a.copy(id = "-1::origin", name = "新宿駅")
    private val station = fixtures.b.copy(id = "-1::station")
    private val day = DaySchedule(
        "day", "新宿", "2026-12-22", "14:04", "Asia/Tokyo",
        rules = mapOf(
            origin.id to StopRule(0, personal = true, hideOnShare = true),
            fixtures.a.id to StopRule(0, visitId = "first", individualMinutes = 10),
            fixtures.b.id to StopRule(15, visitId = "second"),
            station.id to StopRule(0, personal = true),
        ),
    )
    private val plan = fixtures.transitPlan(fixtures.walk(seconds = 56 * 60.0, to = fixtures.b)).copy(
        departureTime = "2026-12-22T14:04:00+09:00", arrivalTime = "2026-12-22T17:33:00+09:00",
        orderedPoints = listOf(origin, fixtures.a, fixtures.b), selectedPoints = listOf(origin, fixtures.a, fixtures.b),
        schedule = day,
    )

    @Test fun originAndReturnDoNotShiftARealZeroMinuteStop() {
        val ends = day.copy(returnPointId = station.id).endpoints()
        assertEquals(listOf(null, 1, 2, null), ends.numbers(plan.orderedPoints + station))
        assertEquals("起点", ends.label(origin.id))
        assertEquals("返程", ends.label(station.id))
        assertEquals(listOf(1, 2, 3), null.endpoints().numbers(plan.orderedPoints))
        assertEquals(2, firstStopNumber(plan.copy(orderedPoints = listOf(fixtures.b)), setOf(origin.id, fixtures.a.id)))
    }

    @Test fun arrivalDoesNotIncludeTheFinalVisit() {
        assertEquals("17:33 到达末站，停留 15 分钟，17:48 结束", plan.lastVisitTimes(plan.estimateDay(Instant.EPOCH), day.zone))
        val late = plan.copy(arrivalTime = "2026-12-22T23:55:00+09:00")
        assertEquals("23:55 到达末站，停留 15 分钟，次日 00:10 结束", late.lastVisitTimes(late.estimateDay(Instant.EPOCH), day.zone))
        val distant = plan.copy(arrivalTime = "2026-12-24T23:55:00+09:00")
        assertEquals("2026-12-24 23:55 到达末站，停留 15 分钟，2026-12-25 00:10 结束",
            distant.lastVisitTimes(distant.estimateDay(Instant.EPOCH), day.zone))
        val zero = plan.copy(legs = listOf(fixtures.walk(to = fixtures.a)))
        assertNull(zero.lastVisitTimes(zero.estimateDay(Instant.EPOCH), day.zone))
        val returning = plan.copy(schedule = day.copy(returnPointId = station.id))
        assertNull(returning.lastVisitTimes(returning.estimateDay(Instant.EPOCH), day.zone))
        assertNull(plan.lastVisitTimes(plan.estimateDay(Instant.EPOCH).copy(reliable = false), day.zone))
    }
}
