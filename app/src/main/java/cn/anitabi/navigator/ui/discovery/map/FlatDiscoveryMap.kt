package cn.anitabi.navigator.ui.discovery.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.graphics.withRotation
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.map.FlatCamera
import cn.anitabi.navigator.ui.map.FlatMapSurface
import cn.anitabi.navigator.ui.map.FlatProjection
import cn.anitabi.navigator.ui.map.RingVertex
import cn.anitabi.navigator.ui.map.fittedFlatCamera

@Composable
internal fun FlatDiscoveryMap(
    state: DiscoveryMapState, scene: DiscoveryMapScene, modifier: Modifier, events: State<DiscoveryMapEvents>,
) {
    val map = remember(scene.density) { FlatDiscoveryCamera(scene.density) { at, long -> state.pictureTap?.invoke(at, long) == true } }
    DisposableEffect(map) {
        state.adapter = map
        onDispose { if (state.adapter === map) state.adapter = null }
    }
    val padding = with(scene.fontDensity) {
        PaddingValues(start = scene.padding.left.toDp(), top = scene.padding.top.toDp(),
            end = scene.padding.right.toDp(), bottom = scene.creditBottom ?: scene.padding.bottom.toDp())
    }
    FlatMapSurface(map, modifier, padding, scene.controlAreas, { state.resize(it.width, it.height, events.value) },
        state.credits, map::draw)
}

/** Reuse discovery's spatial index, viewport selection, candidate lists, camera commands and artwork. */
private class FlatDiscoveryCamera(
    density: Float, private val pictureTap: (ScreenPoint, Boolean) -> Boolean,
) : FlatCamera(density), DiscoveryMapAdapter {
    private data class Mark(val site: GeoPoint, val image: DiscoveryMarkerBitmap, val selected: Boolean)
    private val marks = mutableStateMapOf<String, Mark>()
    private var dots by mutableStateOf<DiscoveryDotSource?>(null)
    private var user by mutableStateOf<Mark?>(null)
    private var heading by mutableFloatStateOf(0f)
    private var accuracy by mutableDoubleStateOf(0.0)
    private var outline by mutableStateOf<List<List<RingVertex>>>(emptyList())
    private var lineColor by mutableIntStateOf(0)
    private var onHit: (String) -> Unit = {}
    private var blank: (ScreenPoint) -> Unit = {}
    private var placed = false
    override val centresOnContent = true

    override fun displayCoordinate(id: String, source: GeoPoint) = source
    override fun trimCoordinates(ids: Set<String>) = Unit
    override fun camera() = projection.pose
    override fun project(displayCoordinate: GeoPoint) = projection.project(displayCoordinate)
    override fun projector() = projection.project
    override fun bounds() = projection.bounds(viewport.width, viewport.height)
    override fun fromScreen(point: ScreenPoint) = projection.worldAt(point).toGeo()
    override fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int) {
        val middle = padding.content(width, height).center
        val center = if (placed) fromScreen(middle) else camera().center
        // First layout is immediately followed by restore. Reporting idle here would save the
        // default overview over the requested camera before it has been applied.
        show(camera().copy(center = center), middle, settle = placed)
        placed = true
    }

    override fun listen(
        onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit,
        onMarker: (String) -> Unit, onMapTap: (ScreenPoint) -> Unit,
    ) {
        onRest = onIdle
        onMotion = onMove
        this.onGesture = onGesture
        onHit = onMarker
        blank = onMapTap
    }

    override fun tap(point: ScreenPoint, long: Boolean) {
        if (pictureTap(point, long) || long) return
        val hit = marks.entries.sortedByDescending { it.value.selected }.firstOrNull { (_, mark) ->
            val icon = mark.image
            val anchor = project(mark.site)
            val left = anchor.x - icon.bitmap.width * icon.anchorX
            val top = anchor.y - icon.bitmap.height * icon.anchorY
            point.x in left..left + icon.bitmap.width && point.y in top..top + icon.bitmap.height
        }
        if (hit != null) onHit(hit.key) else blank(point)
    }

    override fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit): DiscoveryDotOverlay {
        dots = source
        onTile()
        return DiscoveryDotOverlay { if (dots === source) dots = null }
    }

    override fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) {
        marks[id] = Mark(coordinate, icon, selected)
    }

    override fun remove(id: String) { marks.remove(id) }

    override fun setUserLocation(
        displayCoordinate: GeoPoint?, headingDegrees: Float?, density: Float, dark: Boolean, approximate: Boolean,
    ) {
        heading = headingDegrees ?: 0f
        user = displayCoordinate?.let {
            val look = DiscoveryUserLocationStyle(density, dark, headingDegrees != null, approximate)
            Mark(it, discoveryUserLocationArtwork(look), true)
        }
    }

    override fun setUserAccuracy(displayCoordinate: GeoPoint?, radiusMeters: Float, dark: Boolean) {
        accuracy = radiusMeters.toDouble()
    }

    override fun setOutline(rings: List<List<RingVertex>>, colorArgb: Int?, dark: Boolean) {
        outline = if (colorArgb == null) emptyList() else rings
        lineColor = colorArgb ?: 0
    }

    override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) {
        interrupt()
        show(position)
        onSettled()
    }

    override fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean, onSettled: () -> Unit) {
        val target = if (!minimallyPan) camera().copy(center = coordinate, zoom = zoom) else {
            val offset = focusPan(project(coordinate), content, true)
            projection.transform(projection.pivot, -offset.x, -offset.y, camera().zoom)
        }
        restore(target, onSettled)
    }

    override fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit) {
        if (coordinates.isEmpty()) return onSettled()
        restore(fittedFlatCamera(coordinates, padding.content(width, height).inset(32 * density), density), onSettled)
    }

    override fun resetBearing(onSettled: () -> Unit) = restore(camera().copy(bearing = 0f), onSettled)
    override fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit) =
        fly(camera().copy(center = center, zoom = zoom), durationMillis, onFinish, onCancel)
    override fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit) =
        focus(coordinate, camera().zoom, content, false, onSettled)
    override fun snapshot(onReady: (Bitmap?) -> Unit) = onReady(null)
    override fun stop() = interrupt()
    override fun close() { interrupt(); marks.clear() }

    fun draw(canvas: Canvas, view: FlatProjection) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (outline.isNotEmpty()) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 2
            paint.color = lineColor
            for (ring in outline) {
                val line = Path()
                ring.forEachIndexed { index, vertex ->
                    val at = view.project(WorldPoint((vertex.longitude + 180) / 360, GeoPoint(vertex.latitude, 0.0).toWorld().y).toGeo())
                    if (index == 0) line.moveTo(at.x, at.y) else line.lineTo(at.x, at.y)
                }
                canvas.drawPath(line, paint)
            }
            paint.style = Paint.Style.FILL
        }
        val source = dots
        if (source != null && view.pose.zoom >= INDIVIDUAL_DOT_ZOOM) {
            val style = discoveryDotStyle(view.pose.zoom, density)
            val box = bounds()
            val snapshot = source.snapshot
            val ids = ArrayList<Int>()
            val minY = GeoPoint(box.north, 0.0).toWorld().y
            val maxY = GeoPoint(box.south, 0.0).toWorld().y
            val west = (box.west + 180) / 360
            val east = (box.east + 180) / 360
            if (west <= east) snapshot.query(west, east, minY, maxY, ids) else {
                snapshot.query(west, 1.0, minY, maxY, ids)
                snapshot.query(0.0, east, minY, maxY, ids)
            }
            for (index in ids.sortedBy(snapshot::rankAt)) {
                val at = view.project(snapshot.worldAt(index).toGeo())
                paint.color = source.strokeColor
                canvas.drawCircle(at.x, at.y, style.outerRadiusPx, paint)
                paint.color = snapshot.colorAt(index)
                canvas.drawCircle(at.x, at.y, style.radiusPx, paint)
            }
        }
        fun icon(mark: Mark) {
            val at = view.project(mark.site)
            val image = mark.image
            canvas.drawBitmap(image.bitmap, at.x - image.bitmap.width * image.anchorX,
                at.y - image.bitmap.height * image.anchorY, null)
        }
        marks.values.sortedBy { it.selected }.forEach(::icon)
        user?.let { mark ->
            val at = view.project(mark.site)
            if (accuracy > 0) {
                paint.color = 0x331769e0
                canvas.drawCircle(at.x, at.y, (view.scale * mark.site.toWorld().worldLength(accuracy)).toFloat(), paint)
            }
            canvas.withRotation(heading - view.pose.bearing, at.x, at.y) { icon(mark) }
        }
    }
}
