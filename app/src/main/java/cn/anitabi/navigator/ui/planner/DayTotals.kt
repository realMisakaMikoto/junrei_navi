package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import cn.anitabi.navigator.core.model.DayEstimate
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.estimateDay
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.navigation.rememberNow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun Long.minutesText() = if (this == 0L) "0 分" else CommonCopy.duration((this / 60.0).roundToInt())

/** Never overstate spare time by rounding partial minutes up. */
internal fun Long.spareTimeText() = when {
    this <= 0L -> "0 分"
    this < 60L -> "不足 1 分"
    else -> CommonCopy.duration((this / 60L).toInt())
}

internal fun DayEstimate.marginText(): String? = marginSeconds?.let {
    when {
        it < 0 -> "晚 ${abs(it).minutesText()}"
        it == 0L -> "刚好赶上"
        else -> "提前 ${it.spareTimeText()}"
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
internal fun Instant.clockAt(zone: String) = atZone(ZoneId.of(zone)).format(clockFormat)

/** A very long selection can span several days. Only the first midnight means "tomorrow". */
internal fun ZonedDateTime.clockFrom(start: LocalDate): String {
    val prefix = when (val day = toLocalDate()) {
        start -> ""
        start.plusDays(1) -> "次日 "
        else -> "$day "
    }
    return prefix + format(clockFormat)
}

/** The footer's time and total must both include the last visit. Arrival stays in the timetable. */
internal fun TourPlan.completionLabel(now: Instant, zone: String): String? {
    val estimate = estimateDay(now)
    if (!estimate.reliable) return null
    if (departureTime == null || arrivalTime == null) return times(now).arrival?.let { "预计 $it 到达" }
    val local = ZoneId.of(schedule?.zone ?: zone)
    val finish = clockAt(estimate.finish.atZone(local), now, estimate.begins.atZone(local))
    val end = if (schedule?.returnPointId != null) "回站" else "结束"
    return "预计 $finish $end"
}

/** The timetable ends at arrival. The visit is still part of the user's day. */
internal fun TourPlan.lastVisitTimes(day: DayEstimate, zone: String): String? {
    if (!day.reliable || schedule?.returnPointId != null) return null
    val last = legs.lastOrNull()?.destinationPointId ?: return null
    val minutes = stayAt(last)
    if (minutes <= 0) return null
    val local = ZoneId.of(zone)
    val date = day.begins.atZone(local).toLocalDate()
    fun stamp(time: Instant) = time.atZone(local).clockFrom(date)
    val arrival = day.finish.minusSeconds(minutes * 60L)
    return "${stamp(arrival)} 到达末站，停留 $minutes 分钟，${stamp(day.finish)} 结束"
}

@Composable
internal fun DayTotals(
    plan: TourPlan, modifier: Modifier = Modifier, zone: String = ZoneId.systemDefault().id, prominent: Boolean = false,
) {
    val schedule = plan.schedule
    val now = rememberNow(LocalWindowInfo.current.isWindowFocused)
    val day = remember(plan, now) { plan.estimateDay(now) }
    val clockZone = schedule?.zone ?: zone
    val end = if (schedule?.returnPointId == null) "结束" else "回站"
    val finalVisit = plan.lastVisitTimes(day, clockZone)
    val title = if (day.reliable) {
        val local = ZoneId.of(clockZone)
        val prefix = when {
            prominent -> day.seconds.minutesText()
            day.begins == now -> "现在出发"
            else -> "${day.begins.clockAt(clockZone)} 出发"
        }
        when {
            finalVisit == null -> "$prefix · 预计 ${day.finish.atZone(local).clockFrom(day.begins.atZone(local).toLocalDate())} $end"
            prominent -> "预计用时 $prefix"
            else -> "$prefix · 预计用时 ${day.seconds.minutesText()}"
        }
    } else "全程时间待确认"
    val detail = listOfNotNull(
        "移动 ${day.moves.minutesText()}",
        if (day.waits > 0) "候车 ${day.waits.minutesText()}" else null,
        "停留 ${day.stays.minutesText()}",
    ).joinToString(" · ")
    Column(modifier) {
        if (prominent) Text(title, style = MaterialTheme.typography.titleLarge, color = LocalAppColors.current.ink)
        else SectionTitle(title)
        if (finalVisit != null) Text(finalVisit, color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyLarge)
        Text(detail, color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
        if (schedule?.returnBy != null) {
            val margin = day.marginText()
            Notice(
                if (margin != null) "最晚 ${schedule.returnBy} 回站 · $margin" else "暂时无法确认返程时间，请核对班次。",
                warning = day.marginSeconds?.let { it < 0 } ?: true,
            )
        }
    }
}
