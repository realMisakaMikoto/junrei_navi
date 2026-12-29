package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.routing.TRANSITOUS_ATTRIBUTION
import java.util.Locale

/** Navigation card, transit legs and saved trips. */
object NavigationCopy {
    const val ARRIVED = "到达"
    const val END = "结束导航"

    /** Beside the figures there is room for two characters, and what ends is plain to see. */
    const val END_NOW = "结束"
    const val GO_ON = "去下一站"
    const val FINISH = "完成"

    /** Goes on with a trip that waits: it was stopped, or the app was closed on the way. */
    const val RESUME = "继续"

    /** Before the place is near the user has to tell the app, so the button speaks for them. */
    const val I_ARRIVED = "我已到达"
    const val BACK_HOME = "回到首页"
    const val KEEP_RUNNING = "回到首页，导航继续"
    const val END_TRIP = "结束行程"
    const val REFRESH_TRANSIT = "刷新公交"
    const val REROUTING = "偏离了路线，正在重新规划"

    /** A transit trip is planned again for its timetable, not because the user lost the way. */
    const val REPLANNING = "正在按现在的时间重新规划"
    const val TIMETABLE_WITHOUT_LOCATION = "地下信号弱，按时刻表继续"
    const val WAITING_FOR_LOCATION = "正在等待定位"
    const val TIMETABLE_WITHOUT_PERMISSION = "没有精确定位权限，按时刻表继续"

    /** The app never sees the user arrive then, so they say it with the button, which stands in every card. */
    const val ARRIVE_WITHOUT_PERMISSION = "没有精确定位权限，到了请点“$ARRIVED”"
    const val EDIT_FUTURE = "编辑后续地点"
    const val STOPS = "地点"

    /** Google wants its name written just like this wherever its routes are shown: whole and untranslated. */
    const val SOURCE_GOOGLE = "路线来自 Google Maps"
    const val SOURCE_AMAP = "路线来自高德地图"
    const val SOURCE_BAIDU = "路线来自百度地图"
    const val SOURCE_TRANSITOUS = TRANSITOUS_ATTRIBUTION
    const val RECOVER_TITLE = "上次的导航还没结束"
    const val FINISHED = "全部地点都到了"

    const val DAY_ENDED = "今天结束"

    fun completionCounts(plan: TourPlan, progress: NavigationProgress): List<String> {
        val schedule = plan.schedule ?: return emptyList()
        if (schedule.movedCount == 0 && schedule.skippedCount == 0) return emptyList()
        val reached = progress.completedPointIds.count { schedule.rules[it]?.visitId?.isNotEmpty() == true }
        return listOf("已到 $reached 个", "改期 ${schedule.movedCount} 个", "跳过 ${schedule.skippedCount} 个")
    }

    fun finished(plan: TourPlan, progress: NavigationProgress): String {
        val counts = completionCounts(plan, progress)
        return if (counts.isEmpty()) FINISHED else counts.joinToString(" · ", prefix = "$DAY_ENDED · ")
    }

    const val ENDED = "这次巡礼已结束"
    const val BACK_TO_START = "回到起点"
    const val NONE = "没有进行中的导航"
    const val STOP_DONE = "已到"
    const val STOP_NEXT = "下一站"
    const val STATE_PLANNED = "待出发"
    const val STATE_ARRIVING = "快到了"
    const val STATE_DWELLING = "停留中"
    const val STATE_NEXT_STOP = "准备去下一站"

    /** Heads the ride a walk leads to. */
    const val NEXT_RIDE = "接下来"
    const val BOARD = "上车"
    const val ALIGHT = "下车"
    const val DEPARTURE_STOP = "出发站"
    const val ARRIVAL_STOP = "到达站"
    const val CANCELLED = "这班车取消了，正在重新规划"
    const val REALTIME = "实时班次"
    const val LAST_STOP = "这是最后一站"

    fun leg(index: Int, total: Int) = "第 $index 段 · 共 $total 段"
    fun arrivedAt(name: String) = "已到 $name"
    fun nextStop(name: String) = "下一站 $name"
    fun arrival(clock: String) = "$clock 到达"

    /** The part of the time to the next place that is spent waiting for its rides. */
    fun waiting(duration: String) = "含等车 $duration"
    const val BUS_ARRIVALS = "在高德地图看几分钟到站"
    const val BUS_ARRIVAL_SOON = "即将到站"
    const val BUS_ARRIVAL_MINUTES = "约 %d 分钟到"
    const val BUS_ARRIVAL_SOURCE = "车来了"
    const val BUS_ARRIVAL_UPDATED = "更新于 %s"

    const val NEXT_BUS = "下一辆"
    const val NO_BUS_FORECAST = "暂无实时到站预测"

    fun busArrival(minutes: Int?, stopsAway: Int? = null): String {
        if (minutes == null) return BUS_ARRIVAL_SOON
        val time = BUS_ARRIVAL_MINUTES.format(Locale.ROOT, minutes)
        return if (stopsAway != null && stopsAway > 0) "$time · $stopsAway 站" else time
    }
    fun updatedAt(clock: String) = BUS_ARRIVAL_UPDATED.format(Locale.ROOT, clock)
    fun leavesIn(minutes: Long) = if (minutes < 1) "还有不到 1 分钟" else "还有 $minutes 分钟"
    fun setOutBy(clock: String) = "最晚 $clock 动身"

    /** A time by the clock of the places, on a phone that shows another one. */
    fun localTime(clock: String) = "当地时间 $clock"

    /** How long the way is where no timetable says how long the wait for its rides takes. */
    fun about(duration: String) = "约 $duration"
    fun boardAt(stop: String) = "从 $stop 上车"
    fun done(done: Int, total: Int) = "$done / $total"

    /** What the whole route still has, beside the large figure for the next place. */
    fun remainingRoute(distance: String) = "全程还有 $distance"
    fun platform(name: String) = "站台 $name"
    fun progress(done: Int, total: Int) = "已到 $done / $total 个地点"
}

/** Dialog for changing the stops after the current target. */
object FutureStopsCopy {
    const val TITLE = "后续地点"
    const val LOCKED = "已到的地点和当前目标不能改"
    const val EMPTY = "后面没有地点了"
    const val FIXED_END = "终点"
    const val UP = "上移"
    const val DOWN = "下移"
    const val ADDABLE = "可以加入的地点"
    const val ADD = "加入"
    const val MORE = "看更多地点"

    /** Said of a place the user comes past anyway. */
    const val BESIDE_ROUTE = "就在路线旁"
    const val SAVE = "保存"
    const val SAVING = "保存中"

    /** What takes the time while the change is saved. */
    const val PLANNING = "正在规划新的路线"

    fun fromRoute(distance: String) = "离路线 $distance"
}

object SavedTripCopy {
    const val CONTINUE = "继续行程"
    const val REPLAN = "重新规划路线"

    /** A finished trip stays as the record it is; this plans the same places as a new one. */
    const val AGAIN = "再走一次"
    const val OLD_START = "没能从现在的位置出发，路线从上次的出发位置开始"
    const val LAST_PLACE_START = "没能从现在的位置出发，路线从上一个到过的地点开始"
    const val TIME_PASSED = "原来选的时间已经过了，改成现在出发"
    const val FAILED = "这个行程打不开，请返回后重试"
    const val GONE = "这个行程已经不在了"
    const val NEEDS_NETWORK = "继续时会重新规划路线，要联网"
    const val ANOTHER_RUNNING = "另一个行程正在导航，先结束它再继续"
    const val CANNOT_RESTORE = "这个行程现在无法恢复，请更新应用后再试"
    const val CANNOT_PLAN = "没能重新规划这个行程，请在首页重新选地点"
    const val DELETE_TITLE = "删除这个行程？"
    const val DELETE_BODY = "删掉就找不回来了"
    const val DELETE_FAILED = "没删掉，请再试一次"
    const val REPLACE_TITLE = "换掉现在选的地点？"
    const val REPLACE = "换掉"

    fun replaceBody(n: Int) = "行程里的 $n 个地点还没生成过路线，会换成这个行程的地点"
}
