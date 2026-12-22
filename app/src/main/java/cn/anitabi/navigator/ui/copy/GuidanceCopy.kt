package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.core.model.TurnKind

/** What stands at the top of the map while navigating, and the controls on the map. */
object GuidanceCopy {
    const val RECENTER = "回到我的位置"
    const val OVERVIEW = "看全程"
    const val VOICE_OFF = "关闭语音提示"
    const val VOICE_ON = "打开语音提示"
    const val NORTH_UP = "改为正北朝上"
    const val HEADING_UP = "改为朝前进方向"
    const val START = "起点"

    /** Where a taxi waits that follows a walk; no service names the spot. */
    const val PICK_UP = "上车点"

    /** A turn the route service named in no known way: its words tell it, the sign only says that one comes. */
    const val UNKNOWN_TURN = "注意路口"

    fun arriveAt(place: String) = "到达 $place"
    fun walkTo(place: String) = "步行到 $place"
    fun taxiTo(place: String) = "打车到 $place"
    fun headTo(place: String) = "前往 $place"

    /** Which way the ride goes and how many stops it takes, as far as that is known, and where to get off. */
    fun ride(towards: String?, length: String?, stop: String) = listOfNotNull(towards, length, "在 $stop 下车").joinToString("，")
    fun departs(time: String) = "$time 发车"
    fun then(turn: TurnKind) = "然后${turn(turn)}"

    /** One sentence for a screen reader, as "120 米后左转". */
    fun inDistance(distance: String, what: String) = "${distance}后$what"

    fun turn(kind: TurnKind): String = when (kind) {
        TurnKind.STRAIGHT -> "直行"
        TurnKind.SLIGHT_LEFT -> "稍向左转"
        TurnKind.LEFT -> "左转"
        TurnKind.SHARP_LEFT -> "向左急转"
        TurnKind.U_TURN_LEFT, TurnKind.U_TURN_RIGHT -> "掉头"
        TurnKind.KEEP_LEFT -> "靠左走"
        TurnKind.SLIGHT_RIGHT -> "稍向右转"
        TurnKind.RIGHT -> "右转"
        TurnKind.SHARP_RIGHT -> "向右急转"
        TurnKind.KEEP_RIGHT -> "靠右走"
        TurnKind.MERGE -> "汇入"
        TurnKind.ROUNDABOUT -> "进环岛"
        TurnKind.FERRY -> "乘渡轮"
        TurnKind.ARRIVE -> "到达"
    }
}
