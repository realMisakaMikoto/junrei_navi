package cn.anitabi.navigator.ui.basemap

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*
import cn.anitabi.navigator.ui.map.RingVertex
import cn.anitabi.navigator.ui.map.RouteUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

/** Vector tile registrations belong exclusively to their MapLibre view. A street view only
 * receives a projected batch for the current WGS-84 viewport and the bounded marker artwork.
 */
internal class DiscoveryPageOverlay(
    private val state: DiscoveryMapState,
    private val density: Float,
    private var dark: Boolean,
) : PageOverlay {
    private class Layer(
        val index: DiscoverySpatialIndex, val source: DiscoveryDotSource, val z: Float, val drawn: () -> Unit,
    ) {
        var global: DiscoveryDotOverlay? = null
    }
    private data class Marker(val point: GeoPoint, val title: String, val icon: DiscoveryMarkerBitmap, val selected: Boolean)
    private var brush = PagePaint(density, dark)
    fun theme(next: Boolean) {
        if (next == dark) return
        dark = next
        brush = PagePaint(density, dark)
    }
    private val layers = mutableListOf<Layer>()
    private class Batch(val version: ViewVersion, val frame: DiscoveryDotFrame)
    private val frames = mutableMapOf<MapLease, Batch>()
    private val markers = linkedMapOf<String, Marker>()
    private var rings = emptyList<List<RingVertex>>()
    private var outlineColor: Int? = null
    private var halo: GeoPoint? = null
    private var user = RouteUser(null, null, false, 0f, discoveryUserLocationColor(dark))
    var owner: SampleController? = null
    var global: MapLibreDiscoveryMapAdapter? = null
        private set
    var markerTap: (String) -> Unit = {}
    var mapTap: (ScreenPoint) -> Unit = {}
    val screenDots: DiscoveryDotFrame? get() {
        val current = owner?.deck?.owner ?: return DiscoveryDotFrame.EMPTY
        if (current.engine == Engine.GLOBAL) return null
        return frames[current]?.takeIf { it.version == owner?.deck?.visibleCamera?.version }?.frame ?: DiscoveryDotFrame.EMPTY
    }

    override fun global(map: MapLibreMap, style: Style): () -> Unit {
        val adapter = MapLibreDiscoveryMapAdapter(map)
        try {
            adapter.attach(style)
            global = adapter
            layers.forEach { it.global = adapter.addDotOverlay(it.source, it.z, it.drawn) }
            markers.forEach { (id, marker) -> adapter.upsert(id, marker.point, marker.title, marker.icon, marker.selected) }
            adapter.setUserLocation(user.point, user.heading, density, dark, user.approximate)
            adapter.setUserAccuracy(halo, user.accuracyMeters, dark)
            adapter.setOutline(rings, outlineColor, dark)
        } catch (error: Exception) {
            global = null
            adapter.close()
            throw error
        }
        return {
            if (global === adapter) {
                global = null
                layers.forEach { it.global = null }
            }
            adapter.close()
        }
    }

    fun add(source: DiscoveryDotSource, z: Float, drawn: () -> Unit): DiscoveryDotOverlay {
        val next = Layer(requireNotNull(state.index), source, z, drawn)
        next.global = global?.addDotOverlay(source, z, drawn)
        layers += next
        // A filter or replacement of the catalogue needs a new street frame even without a move.
        if (owner?.deck?.owner?.engine == Engine.MAINLAND || owner?.status?.loading == true) owner?.refresh()
        return DiscoveryDotOverlay {
            layers.remove(next)
            next.global?.remove()
            next.global = null
        }
    }

    override suspend fun prepare(frame: Frame, camera: BusinessCamera, surface: SampleSurface) {
        if (frame.view.engine == Engine.GLOBAL) return
        val layer = layers.lastOrNull() ?: return
        val known = frames[frame.view]
        if (known != null && known.frame.snapshot === layer.source.snapshot && known.version == frame.version) return
        val prepared = if (surface !is BaiduStreetSurface) streetDots(camera, layer.index, layer.source.snapshot)
            else streetDots(camera, layer.index, layer.source.snapshot) { batch ->
                withContext(Dispatchers.Main.immediate) {
                    awaitFrame()
                    batch.map(surface::project)
                }
            }
        if (layer === layers.lastOrNull()) {
            frames[frame.view] = Batch(frame.version, prepared)
            layer.drawn()
        }
    }

    override fun release(view: MapLease) { frames.remove(view) }

    fun upsert(id: String, point: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) {
        markers[id] = Marker(point, title, icon, selected)
        global?.upsert(id, point, title, icon, selected)
        owner?.deck?.invalidate()
    }

    fun remove(id: String) {
        markers.remove(id)
        global?.remove(id)
        owner?.deck?.invalidate()
    }

    fun location(at: GeoPoint?, bearing: Float?, approximate: Boolean) {
        user = user.copy(point = at, heading = bearing, approximate = approximate)
        global?.setUserLocation(at, bearing, density, dark, approximate)
        owner?.deck?.invalidate()
    }

    fun accuracy(at: GeoPoint?, radius: Float) {
        halo = at
        user = user.copy(accuracyMeters = radius)
        global?.setUserAccuracy(at, radius, dark)
        owner?.deck?.invalidate()
    }

    fun outline(paths: List<List<RingVertex>>, color: Int?) {
        rings = paths
        outlineColor = color
        global?.setOutline(paths, color, dark)
        owner?.deck?.invalidate()
    }

    private fun Marker.rect(screen: ScreenPoint): ScreenRect {
        val left = screen.x - icon.bitmap.width * icon.anchorX
        val top = screen.y - icon.bitmap.height * icon.anchorY
        return ScreenRect(left, top, left + icon.bitmap.width, top + icon.bitmap.height)
    }

    override fun tap(at: ScreenPoint, long: Boolean): Boolean {
        val page = owner ?: return false
        if (!page.deck.isEnabled || !long && !page.status.ready) return false
        if (page.scene == Scene.PICK_EMPTY) {
            if (!long && page.deck.owner?.engine == Engine.GLOBAL) mapTap(at)
            return !long
        }
        if (state.pictureTap?.invoke(at, long) == true) return true
        if (long) return false
        val hit = markers.entries.sortedBy { it.value.selected }.lastOrNull { (_, marker) ->
            page.deck.projected(marker.point)?.let { marker.rect(it).contains(at) } == true
        }
        if (hit != null) markerTap(hit.key) else mapTap(at)
        return true
    }

    override fun draw(canvas: Canvas, view: MapLease, camera: BusinessCamera, surface: SampleSurface) {
        if (view.engine != Engine.MAINLAND) return
        outlineColor?.let { drawOutline(canvas, it, surface) }
        brush.halo(canvas, halo, user.accuracyMeters, user.haloColor, surface)
        val frame = frames[view]?.takeIf { it.version == camera.version }?.frame
        val source = layers.lastOrNull()?.source
        if (frame != null && source != null && frame.snapshot === source.snapshot) {
            val style = discoveryDotStyle(camera.position.zoom, density)
            val paint = brush.paint
            paint.style = Paint.Style.FILL
            for (point in frame.points) {
                val screen = point.screen
                paint.color = source.strokeColor
                canvas.drawCircle(screen.x, screen.y, style.outerRadiusPx, paint)
                paint.color = source.snapshot.colorAt(requireNotNull(source.snapshot.indexOf(point.id)))
                canvas.drawCircle(screen.x, screen.y, style.radiusPx, paint)
            }
        }
        for (marker in markers.values.sortedBy { it.selected }) {
            val rect = marker.rect(surface.project(marker.point) ?: continue)
            canvas.drawBitmap(marker.icon.bitmap, rect.left, rect.top, null)
        }
        brush.user(canvas, user, camera, surface)
    }

    private fun drawOutline(canvas: Canvas, color: Int, surface: SampleSurface) {
        if (rings.isEmpty()) return
        val path = brush.path
        path.rewind()
        for (ring in rings) {
            for ((index, vertex) in ring.withIndex()) {
                val p = GeoPoint(vertex.latitude, (vertex.longitude + 180.0).mod(360.0) - 180.0)
                val screen = surface.project(p) ?: return
                if (index == 0) path.moveTo(screen.x, screen.y) else path.lineTo(screen.x, screen.y)
            }
            path.close()
        }
        val paint = brush.paint
        paint.style = Paint.Style.FILL
        paint.color = if (dark) Color.BLACK else Color.WHITE
        paint.alpha = (255 * OUTLINE_VEIL_OPACITY).toInt()
        path.fillType = Path.FillType.INVERSE_EVEN_ODD
        canvas.drawPath(path, paint)
        path.fillType = Path.FillType.EVEN_ODD
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = OUTLINE_CASING_DP * density
        paint.alpha = (255 * OUTLINE_CASING_OPACITY).toInt()
        canvas.drawPath(path, paint)
        paint.strokeWidth = OUTLINE_LINE_DP * density
        paint.color = color
        canvas.drawPath(path, paint)
    }
}
