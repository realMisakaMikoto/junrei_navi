package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.DayEstimate
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.estimateDay
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun Long.minutesText() = if (this == 0L) "0 分" else CommonCopy.duration((this / 60.0).roundToInt())

internal fun DayEstimate.marginText(): String? = marginSeconds?.let {
    when {
        it < 0 -> "晚 ${abs(it).minutesText()}"
        it == 0L -> "刚好赶上"
        else -> "提前 ${it.minutesText()}"
    }
}

internal fun Instant.clockAt(zone: String) = atZone(ZoneId.of(zone)).format(DateTimeFormatter.ofPattern("HH:mm"))

@Composable
internal fun DayTotals(plan: TourPlan, modifier: Modifier = Modifier, zone: String = ZoneId.systemDefault().id) {
    val schedule = plan.schedule
    val day = remember(plan) { plan.estimateDay(Instant.now()) }
    val clockZone = schedule?.zone ?: zone
    val end = if (schedule?.returnPointId == null) "结束" else "回站"
    val title = if (day.reliable) {
        val next = if (day.finish.atZone(ZoneId.of(clockZone)).toLocalDate() > day.begins.atZone(ZoneId.of(clockZone)).toLocalDate()) "次日 " else ""
        "${day.seconds.minutesText()} · 预计 $next${day.finish.clockAt(clockZone)} $end"
    } else "全程时间待确认"
    val detail = listOfNotNull(
        "移动 ${day.moves.minutesText()}",
        if (day.waits > 0) "候车 ${day.waits.minutesText()}" else null,
        "停留 ${day.stays.minutesText()}",
    ).joinToString(" · ")
    Column(modifier) {
        SectionTitle(title)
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
