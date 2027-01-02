package cn.anitabi.navigator.ui.map

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*

/** Use the same WGS-84 route geometry, stop numbers, overlay taps and follow policy as the native renderer. */
@Composable
internal fun flatRouteMap(page: RoutePage, modifier: Modifier): RouteView {
    val density = LocalDensity.current
    val camera = remember(density) { FlatRouteCamera(density.density) }
    val session = remember(camera) { RouteMapSession(camera, page.last.position) }
    SideEffect {
        camera.onGesture = page.onMoved
        camera.onMotion = { page.movedTo(camera.projection.pose.routePose(), session.isPlaced) }
    }
    val colors = routeColors()
    val guide = page.guidance
    val drawing = remember(page.content, colors, guide?.legIndex) { page.content.drawing(colors, guide?.legIndex) }
    val markers = rememberRouteMarkers(page)
    val part = remember(page.content, guide?.legIndex, guide?.position, colors) {
        guide?.let { page.content.progress(colors, it.legIndex, it.position) }
    }
    val halo = rememberAccuracyHaloMeters(guide?.accuracyMeters.takeIf { guide?.location != null })
    val haloPaint = remember(colors) {
        Paint().apply {
            color = discoveryUserLocationColor(colors.isDark)
            alpha = (ACCURACY_HALO_OPACITY * 255).toInt()
        }
    }
    FlatMapSurface(camera, modifier, page.padding, page.creditObstacles, page.onSize) { canvas, view ->
        if (halo.value > 0f) page.location.value?.let { site ->
            val at = view.project(site)
            val pixels = (site.toWorld().worldLength(halo.value.toDouble()) * view.scale).toFloat()
            canvas.drawCircle(at.x, at.y, pixels, haloPaint)
        }
        if (!page.customStops) {
            for (line in drawing.quiet) canvas.strokeRoute(line, view)
            part?.passed?.let { canvas.strokeRoute(it, view) }
            for (line in drawing.lines) canvas.strokeRoute(line, view)
            part?.ahead?.let { canvas.strokeRoute(it, view) }
        }
        markers.draw(canvas, camera, page, view.pose.bearing)
    }
    return RouteView(session, camera)
}

private fun Canvas.strokeRoute(line: RouteStroke, view: FlatProjection) {
    if (line.requiresBaiduTiles) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (if (line.dotted) line.part.dotWidth else line.part.width) * view.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = line.color
        alpha = (line.part.opacity * 255f).toInt()
        if (line.dotted) pathEffect = DashPathEffect(floatArrayOf(1f, 2 * strokeWidth), 0f)
    }
    val edge = paint.strokeWidth
    val clip = ScreenRect(-edge, -edge, width + edge, height + edge)
    val path = Path()
    var previous = view.project(line.points.first())
    for (index in 1..line.points.lastIndex) {
        val current = view.project(line.points[index])
        val pair = clip.clipSegment(previous, current)
        if (pair != null) {
            val (first, last) = pair
            if (path.isEmpty || !clip.contains(previous)) path.moveTo(first.x, first.y)
            path.lineTo(last.x, last.y)
        }
        previous = current
    }
    if (!path.isEmpty) drawPath(path, paint)
}

private class FlatRouteCamera(density: Float) : FlatCamera(density), RouteCamera, StopProjection {
    override fun project(point: GeoPoint) = projection.project(point)
    private fun room(clear: MapInsetsPx) = ScreenRect(clear.left.toFloat(), clear.top.toFloat(),
        (viewport.width - clear.right).toFloat(), (viewport.height - clear.bottom).toFloat())

    override fun prepare(room: RouteRoom, isFollowing: Boolean) {
        viewport = room.viewport
        interrupt()
    }

    override fun frame(places: List<GeoPoint>, clear: MapInsetsPx, isAnimated: Boolean) {
        if (places.isEmpty()) return
        val box = room(clear)
        show(fittedFlatCamera(places, box, density), box.center)
    }

    override fun goTo(position: RoutePose, clear: MapInsetsPx) {
        show(position.discoveryPosition(), room(clear).center)
    }

    override suspend fun follow(
        framing: FollowFraming, room: RouteRoom, location: State<GeoPoint?>, heading: State<Float?>, isJump: Boolean,
    ) {
        val padding = followPadding(framing, room.insets, room.viewport)
        val pivot = ScreenPoint(((viewport.width + padding[0] - padding[2]) / 2).toFloat(),
            ((viewport.height + padding[1] - padding[3]) / 2).toFloat())
        followUser(framing, location, heading, isJump, current = { projection.pose.routePose() }) { pose, _ ->
            show(pose.discoveryPosition(), pivot)
        }
    }
}
