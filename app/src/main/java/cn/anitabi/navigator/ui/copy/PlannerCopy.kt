package cn.anitabi.navigator.ui.copy


/** Planner, its option layers and the route preview. */
object PlannerCopy {
    const val TITLE = "规划路线"
    const val WALK = "步行"
    const val BIKE = "骑行"
    const val DRIVE = "驾车"
    const val TRANSIT = "公交"
    const val START = "出发"
    const val START_CURRENT = "当前位置"
    const val START_AUTO = "不指定"
    const val END = "结束"
    const val END_BACK = "回到起点"
    const val END_FREE = "自由结束"
    const val END_AT = "在这个地点结束"
    const val STAY = "停留"
    const val STAY_QUESTION = "每个地点停留多久"
    fun stay(minutes: Int) = if (minutes > 0) "每个地点 $minutes 分钟" else "不停留"
    const val TIME = "出发时间"
    const val NOW = "现在出发"
    const val DEPART_AT = "指定出发时间"
    const val ARRIVE_BY = "指定到达时间"
    const val DEPART_ESTIMATE = "按百度地图当前路线估算时间，请以当天实际班次为准"
    const val ARRIVE_BY_UNAVAILABLE = "这里的公交不能按到达时间查"

    /** The chosen time in words, with its day: "明天 09:00 前到达". */
    fun departAt(time: String) = "$time 出发"
    fun arriveBefore(time: String) = "$time 前到达"

    /** Shown where the places keep another clock than the phone. */
    const val LOCAL_TIME = "这里的时间是地点当地的时间"

    /** A chosen time that lies behind. Trips can still be looked up for it. */
    fun passed(schedule: String) = "$schedule · 已过"
    const val NEXT = "下一步"
    const val CONFIRM = "确定"
    const val PREFS = "路线偏好"
    const val FASTEST = "预计最快"
    const val SHORTEST = "距离最短"
    const val BEST = "最佳路线"
    const val FEWER_TRANSFERS = "少换乘"
    const val LESS_WALKING = "少步行"
    const val ORDER = "地点顺序"
    const val ORDER_MINE = "按我排的顺序"
    const val ORDER_AUTO = "自动安排"
    const val TRANSIT_MODES = "交通工具"
    const val TRANSIT_MODES_FIXED = "这里的公交不能按交通工具筛选"
    const val ALL_VEHICLES = "全部方式"
    const val BUS = "公交"
    const val SUBWAY = "地铁"
    const val TRAIN = "火车"
    const val LIGHT_RAIL = "轻轨"
    const val GENERATE = "生成路线"
    const val GENERATING = "正在生成路线"
    fun lookingUp(way: Int, ways: Int) = "正在查询第 $way/$ways 段"
    const val PUTTING_TOGETHER = "正在整理完整路线"

    /** Google asks apps to say that its walking and cycling routes are still in beta. */
    const val BETA = "步行和骑行路线是测试版，请以现场道路为准"
    const val NO_ROUTE = "这几个地点之间没有找到路线"

    /** Headings for what went wrong; the sentence under them says why. */
    const val FAILED = "路线没生成出来"
    const val NO_START = "拿不到当前位置"
    const val NAVIGATION_FAILED = "没能开始导航"
    const val NOT_KEPT = "没能保存"
}

object PreviewCopy {
    /** Shown for a transit trip without a ride in it, which is never passed off as transit. */
    const val WALKED_TRANSIT = "这些地点离得很近，不用坐车，全程步行"
    const val ORDER = "调整顺序"
    const val ORDER_LOCKED = "顺序固定"
    const val REGENERATING = "正在重新生成"
    const val FINISHED = "这次巡礼已走完"
    const val ENDED = "这次巡礼已结束"
    const val GOOGLE_MAPS = "Google 地图"
    const val TRANSITOUS = "Transitous"
    const val REGENERATE = "按新顺序重新生成"
    const val GENERATE_AGAIN = "重新生成路线"
    const val START = "开始导航"
    const val MOVE_UP = "上移"
    const val MOVE_DOWN = "下移"

    /** Said of a trip with a time that was chosen, once the ride found for that time has left. */
    const val LEAVES_NOW = "原来的车已经开走了，改成现在出发"

    fun rideGone(clock: String) = "$clock 的车已经开走了"
}

object RouteMapCopy {
    const val BAIDU_TILES_REQUIRED = "百度路段仅标注站点，导航指引照常"
    const val UNAVAILABLE = "这条路线没法显示在地图上"
    const val ALL_PLACES = "看全部地点"
    const val CURRENT_LOCATION = "当前位置"
}
