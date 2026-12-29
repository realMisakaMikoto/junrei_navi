package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import java.text.Normalizer
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil

/** A margin is a difference between two instants, even across midnight and time zones. */
internal data class Connection(val walking: Long, val window: Long?, val margin: Long?, val interrupted: Boolean) {
    val tight get() = margin != null && margin < 180L
    fun words(ride: TransitLegDetails, now: Instant): String {
        val walk = if (walking > 0) "步行约 ${ceil(walking / 60.0).toInt()} 分" else "未提供换站步行时间"
        if (interrupted || margin == null || window == null) return "换乘 · $walk，班次或衔接时间待确认"
        val result = when {
            margin < 0 -> "预计差 ${ceil(abs(margin) / 60.0).toInt()} 分"
            margin < 60 -> "余量不足 1 分"
            else -> "余量约 ${margin / 60} 分"
        }
        val text = "换乘 ${(window / 60).coerceAtLeast(0)} 分 · $walk · $result"
        if (!tight) return text
        val leaves = ride.departures()
        val scheduled = leaves.firstOrNull()
        val next = leaves.drop(1).firstOrNull { it.toInstant().isAfter(now) &&
            it.toInstant().isAfter(scheduled!!.toInstant().minusSeconds(margin)) }
        val alternative = next?.let { "备选 ${clockAt(it, now, scheduled)}，请核对后续衔接" } ?: "下一班待确认"
        return "$text\n换乘紧张，$alternative"
    }
}

internal fun List<TourLeg>.connectionFor(ride: TransitLegDetails): Connection? {
    val index = indexOfFirst { it.transit === ride }.takeIf { it >= 0 } ?: indexOfFirst { it.transit == ride }
    if (index <= 0) return null
    var before = index - 1
    while (before >= 0 && this[before].transit == null) {
        if (this[before].destinationPointId != null) return null
        before--
    }
    val previous = getOrNull(before)?.takeIf { it.destinationPointId == null }?.transit ?: return null
    val middle = subList(before + 1, index)
    val walk = ceil(middle.filter { it.mode == TravelMode.WALK }.sumOf { it.durationSeconds }).toLong()
    val ends = previous.arrivalTime?.let(::timetableMillisOrNull)
    val starts = ride.departureTime?.let(::timetableMillisOrNull)
    val interrupted = ride.cancelled || previous.cancelled || middle.any { it.mode != TravelMode.WALK }
    val window = if (ends == null || starts == null || interrupted) null else (starts - ends) / 1000L
    return Connection(walk, window, window?.minus(walk), interrupted)
}

private fun noticeKey(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .lowercase().filter(Char::isLetterOrDigit)

/** Use explicit provider fields, including the Chinese and Japanese forms. Free text is never
 * converted into a claimed closure of the route the user is taking. */
private fun RideNotice.field(vararg names: String): String? =
    text?.lineSequence()?.map { it.replace('：', ':').trim() }?.firstOrNull { line ->
        ':' in line && line.substringBefore(':').trim() in names
    }?.substringAfter(':')?.trim()?.takeIf { it.length in 1..120 }

private val RideNotice.section get() = field("受影响的区间", "受影响区间", "影响区间", "運転見合わせ区間", "影響区間")

private fun RideNotice.sameIncident(other: RideNotice): Boolean {
    val titleKey = noticeKey(title)
    val body = noticeKey(text.orEmpty())
    if (body.length >= 16 && body == noticeKey(other.text.orEmpty())) return true
    val sectionKey = section?.let(::noticeKey)
    if (sectionKey != other.section?.let(::noticeKey)) return false
    if (sectionKey == null) return titleKey.isNotEmpty() && titleKey == noticeKey(other.title)
    for (labels in listOf(arrayOf("线路", "路線"), arrayOf("方向"), arrayOf("原因"))) {
        if (field(*labels)?.let(::noticeKey) != other.field(*labels)?.let(::noticeKey)) return false
    }
    return titleKey.isNotEmpty() &&
        titleKey.replace("暂停运营", "暂停运行") == noticeKey(other.title).replace("暂停运营", "暂停运行")
}

internal data class NoticeGroup(val newest: RideNotice, val versions: List<RideNotice>) {
    fun context(ride: TransitLegDetails, now: Instant): String {
        val updated = newest.updatedAt?.let { timeAtStopOrNull(it, ride.departureTimeZone) }
        val stale = updated?.toInstant()?.isBefore(now.minus(24, ChronoUnit.HOURS)) == true
        val words = noticeKey(newest.title + " " + newest.text.orEmpty())
        val named = listOfNotNull(ride.departureStop, ride.arrivalStop)
            .filter { noticeKey(it).length >= 2 && noticeKey(it) in words }
        val section = newest.section
        val impact = when {
            !newest.affectsRide -> "线路通告，未标为影响本段"
            section != null -> "通告区间 $section · 是否影响本段待确认"
            named.size == 2 -> "涉及 ${named.joinToString(" → ")}"
            named.isNotEmpty() -> "通告提及 ${named.first()}，请核对区间"
            !ride.line.isNullOrBlank() && noticeKey(ride.line) in words -> "涉及 ${ride.line}，区间待确认"
            else -> "关联通告，是否影响本段待确认"
        }
        return listOfNotNull(impact, newest.updatedInWords(ride.departureTimeZone, now) ?: "更新时间未知",
            "较早消息，请核对最新运营情况".takeIf { stale },
            "${versions.size} 条相关消息".takeIf { versions.size > 1 }).joinToString(" · ")
    }
}

/** Collapse copies and revised bulletins, keeping every distinct text and its own update time. */
internal fun List<RideNotice>.groupedNotices(): List<NoticeGroup> {
    val groups = mutableListOf<MutableList<RideNotice>>()
    distinct().sortedByDescending { it.updatedAt?.let(::timetableMillisOrNull) ?: Long.MIN_VALUE }.forEach { item ->
        val group = groups.find { item.sameIncident(it.first()) }
        if (group == null) groups.add(mutableListOf(item)) else group.add(item)
    }
    return groups.map { NoticeGroup(it.first(), it) }
}
