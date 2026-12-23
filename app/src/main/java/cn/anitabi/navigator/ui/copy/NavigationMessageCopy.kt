package cn.anitabi.navigator.ui.copy

/**
 * What navigation says about itself: what it is busy with, why it waits or stopped, and what was
 * kept. One sentence each.
 */
object NavigationMessageCopy {
    const val PREPARING = "正在准备导航"

    /** A trip that goes on after the app was closed first needs a position and then a route from there. */
    const val LOCATING = "正在定位，随后规划剩下的路线"
    const val PLANNING = "正在规划剩下的路线"
    const val STOPPING = "正在结束导航"
    const val STOPPED = "导航已停止，可以在“${TripsCopy.TITLE}”里继续"

    const val NO_TRIP = "没有可以继续的行程"
    const val NOT_STARTED = "导航没能开始，请稍后再试"
    const val REOPEN_APP = "导航没能开始，请回到应用里再试一次"
    const val NO_POSITION = "暂时定不到位，到窗边或室外再试一次"
    const val REROUTE_FAILED = "没能重新规划，先按原来的路线走"

    const val PROGRESS_NOT_SAVED = "进度没能存下来，导航已停止，请清理存储空间后再试"
    const val STOP_NOT_SAVED = "停下的位置没能存下来，导航已停止，请清理存储空间后再试"

    /** One step of a trip in a map app: the arrival or the start of the next leg. */
    const val STEP_NOT_SAVED = "这一步没能存下来，请清理存储空间后再试"

    const val EDIT_REFUSED = "行程刚有变化，改动没有保存，请再试一次"
    const val EDIT_CLOSED = "后面的地点现在不能改了，改动没有保存"
    const val EDIT_SAVED_STOPPED = "改动已经保存，但导航停了，点“${CommonCopy.RETRY}”继续"

    /** A trip saved by one of the first releases. */
    const val OLD_TRIP_UNREADABLE = "这个旧行程打不开，原来的记录还在，请不要清除应用数据"

    /** The kind of notification, as the system settings list it. */
    const val CHANNEL = "导航"
    const val CHANNEL_USE = "锁屏和在后台时继续导航"

    /** Under [NavigationCopy.RECOVER_TITLE] in the notification after the phone was restarted. */
    const val RESTORE = "点一下回到应用继续"

    const val BACK_AT_START = "已回到起点"

    /** Where a taxi waits that follows a walk; no service names the spot. */
    const val PICK_UP = "上车点"

    fun taxiTo(place: String) = "打车到 $place"

    /** The trip begins at [place], but the user set out somewhere else: the way goes there first. */
    fun planningWayTo(place: String) = "正在规划去 $place 的路线"

    /** The same when no route there was found. The place is not ticked off either. */
    fun noWayTo(place: String) = "还没到 $place，去那里的路线没能规划出来，先按原来的路线走"

    /** A sentence for the voice, which takes a breath at the comma. */
    fun inDistance(distance: String, what: String) = "${distance}后，$what"

    /** A ride as far as it is known: what to get on, which way it goes and where to get off. */
    fun ride(line: String?, direction: String?, stop: String?) = listOfNotNull(
        line?.let(RouteTextCopy::take) ?: RouteTextCopy.TAKE_TRANSIT,
        direction?.let { "开往 $it" },
        stop?.let { "在 $it 下车" },
    ).joinToString("，")

    fun getOffAt(stop: String?) = if (stop == null) "准备下车" else "准备在 $stop 下车"
}

/** What stands in a route where its service gave no words, and the credit it asks for. */
object RouteTextCopy {
    const val DRIVE_ON = "沿路线继续行驶"
    const val RIDE_ON = "沿路线继续骑行"
    const val WALK_ON = "沿路线继续步行"
    const val WALK_TO_NEXT = "步行前往下一站"
    const val TAXI_TO_NEXT = "打车前往下一站"
    const val TAKE_TRANSIT = "乘坐公共交通"
    const val TRANSITOUS_CREDIT = "公共交通数据：Transitous 及其开放数据来源 · transitous.org"

    fun take(line: String) = "乘坐 $line"
    fun towards(line: String, direction: String) = "$line · 开往 $direction"
}
