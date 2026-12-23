package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TransitTimeMode
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The day the calendar opens on, and the days that can be chosen in it. */
class TimeQuestionTest {
    private val today = LocalDate.of(2026, 12, 24)

    @Test
    fun `the calendar opens on the day chosen before`() {
        val chosen = today.plusDays(9)
        assertEquals(chosen, stateFor(TransitTimeMode.DEPART_AT, chosen).dayToBeginWith(today))
        assertEquals(chosen, stateFor(TransitTimeMode.ARRIVE_BY, chosen).dayToBeginWith(today))
    }

    @Test
    fun `a trip that leaves now names no day for the calendar`() {
        assertEquals(today, stateFor(TransitTimeMode.NOW, today.plusDays(9)).dayToBeginWith(today))
    }

    @Test
    fun `a day that can no longer be asked for gives way to today`() {
        assertEquals(today.minusDays(7), stateFor(TransitTimeMode.DEPART_AT, today.minusDays(7)).dayToBeginWith(today))
        assertEquals(today, stateFor(TransitTimeMode.DEPART_AT, today.minusDays(8)).dayToBeginWith(today))
    }

    @Test
    fun `days from a week ago to a hundred days ahead can be chosen`() {
        val days = TransitDays(today)
        val offered = listOf(-8L, -7L, 0L, 100L, 101L).map { days.isSelectableDate(millisOf(today.plusDays(it))) }

        assertEquals(listOf(false, true, true, true, false), offered)
        assertTrue(days.isSelectableYear(2026) && days.isSelectableYear(2027))
        assertFalse(days.isSelectableYear(2025) || days.isSelectableYear(2028))
    }

    private fun stateFor(mode: TransitTimeMode, day: LocalDate) = PlannerUiState(transitTimeMode = mode, transitDate = day)

    private fun millisOf(day: LocalDate): Long = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
