package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.ExternalMapApp

/** A trip guided leg by leg in a map app: the way in, the floating window, notification and dialogs. */
object ExternalMapCopy {
    const val OPEN = "用外部地图打开"
    const val READY = "准备出发"
    const val PAUSED = "行程已暂停"
    const val LEAVE_NOW = "停留结束，可以开始下一段"
    const val FINISHED = "全部地点都到了"
    const val ENDED = "这次巡礼已结束"
    const val STARTED_FROM = "出发时的位置"

    const val NOTIFICATION_TITLE = "巡礼手帳 · 外部地图"
    const val OPEN_LEG = "打开本段"
    const val CONFIRM_ARRIVAL = "确认到达"
    const val NEXT_LEG = "开始下一段"
    const val LEAVE_EARLY = "提前离开"
    const val PAUSE = "暂停"
    const val RESUME = "继续"
    const val END = "结束"
    const val END_TRIP = "结束行程"
    const val APP = "回应用"
    const val BACK_TO_APP = "返回巡礼手帳"
    const val OVERLAY_SETTINGS = "悬浮窗设置"
    const val NOTIFICATION_SETTINGS = "通知设置"

    const val WAITING_LOCATION = "等待定位"
    const val STAYING = "停留中"
    const val STATUS_ARRIVING = "快到了，到达后请确认"
    const val STATUS_WAS_NEAR = "刚才到过附近，去过了请确认到达"
    const val STATUS_NEXT = "停留结束，等你开始下一段"
    const val STATUS_REACHED = "到了，等你开始下一段"
    const val BALL_ARRIVED = "到了"
    const val BALL_CONFIRM = "确认"
    const val BALL_LEAVE = "出发"
    const val OVERLAY_MOVE = "拖动移动，轻点换个角落"
    const val OVERLAY_RESIZE = "拖动调整大小，轻点切换大小"
    const val OVERLAY_COLLAPSE = "收成贴边的小球"
    const val OVERLAY_EXPAND = "轻点展开，拖动可移动"

    const val OVERLAY_TITLE = "允许显示悬浮窗"
    const val OVERLAY_BODY = "悬浮窗会显示在地图应用上面，用来确认到达和打开下一段。请在接下来的页面里找到巡礼手帳并允许"
    const val OVERLAY_SKIP = "只用通知"
    const val NEED_PRECISE_LOCATION = "判断是否到达需要精确定位权限"
    const val NEED_CONTROL = "请先允许悬浮窗或通知，不然没法在地图应用里继续行程"

    const val WORKING = "请稍等"
    const val EARLY_TITLE = "还没检测到你到了"
    const val EARLY_BODY = "定位还没有连续 15 秒在目标 80 米以内，仍然确认到达吗"
    const val END_TITLE = "结束这次巡礼"
    const val END_BODY = "定位、通知和悬浮窗都会停下，到过的地点都记着，没走完的以后可以在“${TripsCopy.TITLE}”里继续"
    const val KEEP_GOING = "继续巡礼"
    const val FAILED_TITLE = "没能完成"
    const val CHANGED = "行程状态已经变化，请返回应用查看"
    const val IS_PAUSED = "行程已暂停，请先继续"
    const val NOT_NOW = "现在还不能这样做，请返回应用查看"
    const val REOPEN_APP = "请打开应用后重试"
    const val NO_ANSWER = "没有收到结果，请返回应用查看"
    const val NO_TRIP = "没有正在进行的外部地图行程"

    fun name(app: ExternalMapApp) = when (app) {
        ExternalMapApp.GOOGLE_MAPS -> PreviewCopy.GOOGLE_MAPS
        ExternalMapApp.AMAP -> PreviewCopy.AMAP
    }

    fun preview(app: ExternalMapApp) = when (app) {
        ExternalMapApp.GOOGLE_MAPS -> "会按这个顺序逐段打开 Google 地图，时间和距离请在那里看"
        ExternalMapApp.AMAP -> "会按这个顺序逐段打开高德地图，时间和距离请在那里看"
    }

    fun openIn(app: ExternalMapApp) = when (app) {
        ExternalMapApp.GOOGLE_MAPS -> "在 Google 地图打开"
        ExternalMapApp.AMAP -> "在高德地图打开"
    }

    fun plannedBy(app: ExternalMapApp) = when (app) {
        ExternalMapApp.GOOGLE_MAPS -> "路线由 Google 地图规划"
        ExternalMapApp.AMAP -> "路线由高德地图规划"
    }

    fun failed(app: ExternalMapApp) = when (app) {
        ExternalMapApp.GOOGLE_MAPS -> "没能打开 Google 地图，也没有可用的浏览器"
        ExternalMapApp.AMAP -> "没能打开高德地图，请先安装高德地图"
    }

    fun heading(target: String, app: ExternalMapApp) = "前往 $target，${plannedBy(app)}"
    fun arriving(target: String) = "快到 $target 了，到达后请确认"
    fun wasNear(target: String) = "刚才到过 $target 附近，去过了请确认到达"
    fun staying(target: String) = "已到 $target，正在停留"

    /** Where the trip stops nowhere for long, there is no stay whose end could be told. */
    fun reached(target: String) = "已到 $target，可以开始下一段"
    fun overlayTarget(target: String) = "目标 · $target"
    /** At a place there is no [distance] to tell. */
    fun overlaySummary(leg: Int, count: Int, distance: String?) = listOfNotNull("第 $leg/$count 段", distance).joinToString(" · ")
}
