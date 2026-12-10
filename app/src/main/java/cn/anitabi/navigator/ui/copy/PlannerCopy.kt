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
    const val END = "结束"
    const val END_LAST = "在最后一个地点结束"
    const val END_BACK = "回到出发点"
    const val END_FREE = "自由结束"
    const val STAY = "停留"
    const val STAY_QUESTION = "每个地点停留多久"
    fun stay(minutes: Int) = "每个地点 $minutes 分钟"
    const val TIME = "出发时间"
    const val NOW = "现在出发"
    const val DEPART_AT = "指定出发时间"
    const val ARRIVE_BY = "指定到达时间"
    const val PREFS = "路线偏好"
    const val FASTEST = "预计最快"
    const val SHORTEST = "距离最短"
    const val BEST = "最佳路线"
    const val FEWER_TRANSFERS = "少换乘"
    const val LESS_WALKING = "少步行"
    const val GENERATE = "生成路线"
    const val GENERATING = "正在生成路线"
    const val JAPAN_TRANSIT = "日本的公交要在 Google 地图里逐段查看"
    const val BETA = "步行和骑行路线是测试版，请以现场道路为准"
    const val NO_ROUTE = "这几个地点之间没有找到路线"
    const val FAILED = "路线没生成出来"
}

object PreviewCopy {
    const val REGENERATE = "按新顺序重新生成"
    const val START = "开始导航"
    const val START_JAPAN = "开始逐段查看"
    const val MOVE_UP = "上移"
    const val MOVE_DOWN = "下移"
    fun leg(mode: String, minutes: Int, meters: Double) = "$mode ${CommonCopy.duration(minutes)} · ${CommonCopy.distance(meters)}"
}
