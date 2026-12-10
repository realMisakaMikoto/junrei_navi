package cn.anitabi.navigator.ui.copy

/** Navigation card, transit legs, external hand-off and saved trips. */
object NavigationCopy {
    const val NEXT = "下一站"
    const val ARRIVED = "到达"
    const val END = "结束导航"
    const val EDIT_FUTURE = "编辑后续地点"
    const val SOURCE = "路线来自 Google Routes"
    const val OPEN_GOOGLE_MAPS = "在 Google 地图打开"
    const val NEXT_LEG = "下一段"
    const val PAUSE = "暂停"
    const val RESUME = "继续"
    const val PAUSED = "已暂停"
    const val REFRESH_TRANSIT = "刷新公交"
    const val RECOVER_TITLE = "上次的导航还没结束"
    const val RECOVER = "继续导航"
    const val FINISHED = "这次巡礼结束了"
    fun eta(time: String) = "预计 $time 到"
    fun leg(index: Int, total: Int) = "第 $index 段 · 共 $total 段"
}

object SavedTripCopy {
    const val CONTINUE = "继续行程"
    const val REPLAN = "重新规划路线"
}
