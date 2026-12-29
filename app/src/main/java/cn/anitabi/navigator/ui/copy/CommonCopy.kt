package cn.anitabi.navigator.ui.copy

import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Shared words and units. Rules (enforced by CopyStyleTest): say the thing itself,
 * no technical terms, no exclamation marks, no emoji, no sentence-final 。 on labels.
 */
object CommonCopy {
    const val CLOSE = "关闭"
    const val BACK = "返回"
    const val CANCEL = "取消"
    const val DONE = "完成"
    const val RETRY = "重试"
    const val LOADING = "加载中"
    const val MORE = "更多"
    const val REMOVE = "移出"
    const val DELETE = "删除"
    const val EXPAND = "展开"
    const val COLLAPSE = "收起"
    const val FOLDED = "已收起"
    const val UNFOLDED = "已展开"

    /** What a place is called that nobody gave a name, and one whose name is still to come. */
    const val NAMELESS_PLACE = "未命名地点"
    const val NAME_NOT_LOADED = "名字还没加载"

    fun points(n: Int) = "$n 个地点"
    fun frames(n: Int) = "$n 个镜头"
    fun works(n: Int) = "$n 部作品"
    fun trips(n: Int) = "$n 个行程"
    fun episode(n: Number) = "第 $n 话"

    /** Badge on screenshots, for example "EP03 08:12". */
    fun episodeBadge(episode: Int?, timecodeSeconds: Int?): String? {
        if (episode == null && timecodeSeconds == null) return null
        val ep = episode?.let { "EP" + it.toString().padStart(2, '0') }
        val tc = timecodeSeconds?.let { timecode(it) }
        return listOfNotNull(ep, tc).joinToString(" ")
    }

    fun timecode(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%02d:%02d", m, sec)
    }

    /** 今天, 12月22日, and the year only when it is another one. */
    fun day(date: LocalDate, today: LocalDate): String = when {
        date == today -> "今天"
        date == today.minusDays(1) -> "昨天"
        date == today.plusDays(1) -> "明天"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }

    /** 800 米 below one kilometre, otherwise 1.2 公里. */
    fun distance(meters: Double): String {
        val rounded = (meters / 10).roundToInt() * 10
        if (rounded < 1_000) return "${rounded.coerceAtLeast(10)} 米"
        val km = meters / 1_000
        return if (km >= 100) "${km.roundToInt()} 公里" else String.format(Locale.ROOT, "%.1f 公里", km)
    }

    fun straightDistance(meters: Double) = "直线 ${distance(meters)}"

    /** A 15 m transfer and a 20 m transfer can be on different sides of an exit. */
    fun walkingDistance(meters: Double) = if (meters in 0.0..<100.0) "${meters.roundToInt()} 米" else distance(meters)

    /** How long a way takes that was given in [seconds]. */
    fun travelTime(seconds: Double) = duration((seconds / 60).roundToInt())

    /** 8 分, 2 小时 10 分, 3 小时. No way takes no time at all, so the least is 1 分. */
    fun duration(totalMinutes: Int): String {
        val m = totalMinutes.coerceAtLeast(1)
        val h = m / 60
        val rest = m % 60
        return when {
            h == 0 -> "$rest 分"
            rest == 0 -> "$h 小时"
            else -> "$h 小时 $rest 分"
        }
    }
}
