package cn.anitabi.navigator.ui.basemap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.RouteDrawing
import cn.anitabi.navigator.ui.map.RouteProgress
import cn.anitabi.navigator.ui.map.RouteStroke
import cn.anitabi.navigator.ui.map.RouteUser
import cn.anitabi.navigator.ui.map.StopProjection
import cn.anitabi.navigator.ui.map.USER_SCALE

internal class RoutePageOverlay(private val density: Float, dark: Boolean) : PageOverlay, StopProjection {
    private val brush = PagePaint(density * USER_SCALE, dark)
    private val dashes = mutableMapOf<Float, DashPathEffect>()
    private var onTap: ((ScreenPoint) -> Boolean)? = null
    private var drawing: RouteDrawing? = null
    private var icons = emptyList<Bitmap>()
    private var order = emptyList<Int>()
    private var progress = RouteProgress()
    private var user: RouteUser? = null
    var owner: SampleController? = null
    /** Device tests count overlay draws, including those between touch down and camera idle. */
    var onRouteDraw: ((MapLease, Int) -> Unit)? = null
    var baiduLinesDrawn = 0
        private set
    override var revision by mutableLongStateOf(0L)
        private set

    fun changed() { revision++ }

    override fun project(point: GeoPoint) = owner?.deck?.projected(point)
    override fun listen(onTap: (ScreenPoint) -> Boolean): () -> Unit {
        this.onTap = onTap
        return { if (this.onTap === onTap) this.onTap = null }
    }

    override fun tap(at: ScreenPoint, long: Boolean): Boolean =
        !long && owner?.status?.ready == true && onTap?.invoke(at) == true

    fun update(next: RouteDrawing?, bitmaps: List<Bitmap>, part: RouteProgress) {
        if (drawing !== next) {
            drawing = next
            order = next?.pins?.let { pins -> pins.indices.sortedBy { pins[it].level } }.orEmpty()
        }
        icons = bitmaps
        progress = part
        refreshNative()
        owner?.deck?.invalidate()
    }

    fun refreshNative() {
        owner?.deck?.displayedRouteLines?.update(drawing, progress)
    }

    fun updateUser(next: RouteUser?) {
        user = next
        owner?.deck?.invalidate()
    }

    override fun draw(canvas: Canvas, view: MapLease, camera: BusinessCamera, surface: SampleSurface) {
        val native = owner?.deck?.takeIf { it.owner === view }?.displayedRouteLines
        baiduLinesDrawn = native?.count ?: 0
        fun drawStroke(stroke: RouteStroke) {
            if (stroke.requiresBaiduTiles && native?.useCanvas != true) return
            line(canvas, stroke, surface)
        }
        user?.let { brush.halo(canvas, it.point, it.accuracyMeters, it.haloColor, surface) }
        drawing?.let { route ->
            route.quiet.forEach(::drawStroke)
            progress.passed?.let(::drawStroke)
            route.lines.forEach(::drawStroke)
            progress.ahead?.let(::drawStroke)
            for (i in order) {
                val at = surface.project(route.pins[i].point) ?: continue
                val icon = icons[i]
                canvas.drawBitmap(icon, at.x - icon.width / 2f, at.y - icon.height / 2f, null)
            }
        }
        user?.let { brush.user(canvas, it, camera, surface) }
        onRouteDraw?.invoke(view, baiduLinesDrawn)
    }

    private fun line(canvas: Canvas, stroke: RouteStroke, surface: SampleSurface) {
        val part = stroke.part
        val width = (if (stroke.dotted) part.dotWidth else part.width) * density
        val paint = brush.paint.apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = stroke.color
            alpha = (255 * part.opacity).toInt()
            pathEffect = if (stroke.dotted) dashes.getOrPut(width) {
                DashPathEffect(floatArrayOf(.01f, width * 2f), 0f)
            } else null
        }
        val path = brush.path
        path.rewind()
        for ((i, point) in stroke.points.withIndex()) {
            // Missing projections must never create a straight connector.
            val screen = surface.project(point) ?: return
            if (i == 0) path.moveTo(screen.x, screen.y) else path.lineTo(screen.x, screen.y)
        }
        canvas.drawPath(path, paint)
        if (stroke.requiresBaiduTiles) baiduLinesDrawn++
        paint.pathEffect = null
    }
}
