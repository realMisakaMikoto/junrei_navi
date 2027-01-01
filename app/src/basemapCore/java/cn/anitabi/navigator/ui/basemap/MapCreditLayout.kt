package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import kotlin.math.ceil

/** Keep the measured source strip above overlapping controls, in map-local pixels. */
internal fun creditLift(left: Int, bottom: Int, width: Int, height: Int, obstacles: List<ScreenRect>): Int {
    var lift = 0
    for (control in obstacles.sortedByDescending { it.bottom }) {
        val y = (bottom - lift).toFloat()
        if (control.intersects(ScreenRect(left.toFloat(), y - height, (left + width).toFloat(), y))) {
            lift = ceil(bottom - control.top).toInt()
        }
    }
    return lift
}
