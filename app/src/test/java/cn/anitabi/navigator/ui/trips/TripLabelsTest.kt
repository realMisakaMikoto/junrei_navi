package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TripRecord
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class TripLabelsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 22)
    private val stops = listOf("a", "b", "c", "d").map { PilgrimagePoint(it, "S-$it", GeoPoint(1.0, it.first().code.toDouble())) }
    private val plan = TourPlan(
        id = "t", anime = Anime(7, "W7", nameCn = "作品七"), selectedPoints = stops, orderedPoints = stops,
        legs = emptyList(), mode = TravelMode.WALK, objective = RouteObjective.SHORTEST,
        endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = GeoPoint(0.0, 0.0),
    )

    @Test
    fun howFarATripGotIsSaidInOneWay() {
        assertEquals("待出发", tripStatus(StoredTourV2.from(plan, null)))
        assertEquals("已到 1 / 4", tripStatus(stored(NavigationState.PLANNED, "a")))
        assertEquals("已到 0 / 4", tripStatus(stored(NavigationState.NAVIGATING)))
        assertEquals("已到 2 / 4", tripStatus(stored(NavigationState.DWELLING, "a", "b")))
        assertEquals("走完了", tripStatus(stored(NavigationState.COMPLETED, "a", "b", "c", "d")))
        assertEquals("已结束 · 已到 2 / 4", tripStatus(stored(NavigationState.ENDED, "a", "b")))
        assertEquals("已结束", tripStatus(stored(NavigationState.ENDED)))
    }

    @Test
    fun aTripStoppedAtItsLastPlaceIsSaidToBeDone() {
        val stopped = stored(NavigationState.PLANNED, "a", "b", "c", "d")
        assertEquals("走完了", tripStatus(stopped))
        assertEquals("The way back is left", "已到 4 / 4", tripStatus(stopped.copy(endPolicy = EndPolicy.RETURN_TO_START)))
        assertEquals("It is still there", "已到 4 / 4", tripStatus(stored(NavigationState.DWELLING, "a", "b", "c", "d")))
    }

    @Test
    fun aRowTellsTripsToTheSameWorkApart() {
        assertEquals("今天 · 步行 · 4 个地点 · 待出发", summary(today.atTime(0, 0)))
        assertEquals("昨天 · 步行 · 4 个地点 · 待出发", summary(today.minusDays(1).atTime(23, 59)))
        assertEquals("12月3日 · 步行 · 4 个地点 · 待出发", summary(LocalDateTime.of(2026, 12, 3, 12, 0)))
        assertEquals("2025年12月22日 · 步行 · 4 个地点 · 待出发", summary(LocalDateTime.of(2025, 12, 22, 12, 0)))
    }

    private fun stored(state: NavigationState, vararg reached: String) =
        StoredTourV2.from(plan, NavigationProgress("t", completedPointIds = reached.toSet(), state = state))

    private fun summary(savedAt: LocalDateTime): String {
        val trip = SavedTour(StoredTourV2.from(plan, null), plan, null, routeNeedsRefresh = true)
        return tripSummary(TripRecord(trip, savedAt.atZone(zone).toInstant().toEpochMilli()), today, zone)
    }
}
