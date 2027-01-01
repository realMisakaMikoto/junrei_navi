package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.RouteDrawing
import cn.anitabi.navigator.ui.map.RouteProgress
import cn.anitabi.navigator.ui.map.RouteStroke
import com.baidu.mapapi.map.BaiduMap
import com.baidu.mapapi.map.Polyline
import com.baidu.mapapi.map.PolylineOptions
import com.baidu.mapapi.model.LatLng

/** One overlay set per presented Baidu texture. The SDK moves these paths with its own
 * tiles. A camera frame never rebuilds geometry or queries each vertex's screen position. */
internal class BaiduRouteLines(
    private val map: BaiduMap,
    private val density: Float,
    private val display: (GeoPoint) -> LatLng,
) {
    private class Line(val native: Polyline, var stroke: RouteStroke)
    private val lines = mutableMapOf<Slot, Line>()
    private data class Slot(val layer: Int, val index: Int = 0)
    private var drawing: RouteDrawing? = null
    private var progress: RouteProgress? = null
    var useCanvas = false
        private set
    val count get() = lines.size
    var creations = 0
        private set

    fun update(next: RouteDrawing?, part: RouteProgress) {
        if (useCanvas || (drawing === next && progress == part)) return
        try {
            if (next !== drawing) {
                group(1, next?.quiet.orEmpty())
                group(3, next?.lines.orEmpty())
            }
            put(Slot(2), part.passed.takeIf { next != null })
            put(Slot(4), part.ahead.takeIf { next != null })
            drawing = next
            progress = part
        } catch (_: RuntimeException) {
            // Some devices may refuse an overlay. Keep the same verified texture as
            // the sole permitted fallback, without ever joining missing geometry.
            clear()
            useCanvas = true
        }
    }

    private fun group(layer: Int, strokes: List<RouteStroke>) {
        strokes.forEachIndexed { index, stroke -> put(Slot(layer, index), stroke) }
        for (slot in lines.keys.filter { it.layer == layer && it.index >= strokes.size }) put(slot, null)
    }

    private fun put(slot: Slot, stroke: RouteStroke?) {
        if (stroke == null || !stroke.requiresBaiduTiles) {
            lines.remove(slot)?.native?.remove()
            return
        }
        val old = lines[slot]
        if (old?.stroke == stroke) return
        val color = (stroke.color and 0x00ffffff) or ((stroke.part.opacity * 255).toInt() shl 24)
        val width = density * if (stroke.dotted) stroke.part.dotWidth else stroke.part.width
        if (old == null) {
            val options = PolylineOptions().points(stroke.points.map(display)).width(width).color(color)
                .dottedLine(stroke.dotted).clickable(false).zIndex(slot.layer)
            lines[slot] = Line(checkNotNull(map.addOverlay(options) as? Polyline), stroke)
            creations++
        } else {
            val prior = old.stroke
            if (prior.points != stroke.points) old.native.points = stroke.points.map(display)
            if (prior.color != stroke.color || prior.part != stroke.part) old.native.color = color
            if (prior.dotted != stroke.dotted) old.native.setDottedLine(stroke.dotted)
            if (prior.part != stroke.part || prior.dotted != stroke.dotted) old.native.setWidth(width)
            old.stroke = stroke
        }
    }

    fun clear() {
        lines.values.forEach { runCatching { it.native.remove() } }
        lines.clear()
        drawing = null
        progress = null
    }
}
