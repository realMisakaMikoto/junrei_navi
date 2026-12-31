package cn.anitabi.navigator.ui.basemap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.drawRoute
import com.baidu.mapapi.map.BaiduMap
import com.baidu.mapapi.map.BitmapDescriptorFactory
import com.baidu.mapapi.map.MarkerOptions
import com.baidu.mapapi.map.PolylineOptions
import com.baidu.mapapi.model.LatLng
import kotlin.math.round
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** All authored overlays and the offline imitation stay in the two isolated APKs. */
internal object StudyMap : MapExample {
    override fun coverage() = ViewportCoverage.testOnly(listOf(SampleScene.testArea))

    override fun street(context: Context, art: SampleArt, events: SurfaceEvents, slow: Boolean): SampleSurface =
        SampleStreet(context, art, events, slow)

    override fun global(style: Style, art: SampleArt, online: Boolean) = with(style) {
        if (!online) {
            val features = SampleScene.blocks.map { road ->
                Feature.fromGeometry(LineString.fromLngLats(road.map { Point.fromLngLat(it.longitude, it.latitude) }))
            }
            addSource(GeoJsonSource("sample-streets", FeatureCollection.fromFeatures(features)))
            addLayer(LineLayer("sample-ways", "sample-streets").withProperties(
                PropertyFactory.lineColor(art.road), PropertyFactory.lineWidth(5f),
            ).apply { minZoom = 11f })
        }
        if (art.page != null) return@with
        val legs = SampleScene.walk.map { stroke ->
            TourLeg(stroke.points.first(), stroke.points.last(), TravelMode.WALK,
                if (stroke.dotted) emptyList() else stroke.points,
                emptyList(), 0.0, 0.0, "TEST_ONLY")
        }
        drawRoute(this, RouteMapContent(listOf(SampleScene.stop), legs), art.colors, listOf(art.icon), null)
    }

    override fun native(map: BaiduMap, art: SampleArt, density: Float, display: (GeoPoint) -> LatLng): () -> Unit {
        val icon = BitmapDescriptorFactory.fromBitmap(art.icon)
        SampleScene.walk.forEach { stroke ->
            checkNotNull(map.addOverlay(PolylineOptions().points(stroke.points.map { display(it) })
                .color(art.colors.way).width(5f * density).dottedLine(stroke.dotted)))
        }
        checkNotNull(map.addOverlay(MarkerOptions().position(display(SampleScene.stop.coordinate))
            .icon(icon).anchor(.5f, .5f)))
        return { icon.recycle() }
    }

    override fun draw(canvas: Canvas, surface: SampleSurface, density: Float, caption: Paint,
        online: Boolean, global: Boolean): ScreenPoint? {
        val pin = surface.project(SampleScene.stop.coordinate)
        if (online) return pin
        pin?.let { canvas.drawText("田子坊", it.x, it.y + 36f * density, caption) }
        if (!global) return pin
        val placed = mutableListOf<ScreenPoint>()
        for ((name, camera) in SampleScene.destinations) {
            if (name == "田子坊") continue
            val at = surface.project(camera.center) ?: continue
            if (at.x !in 0f..canvas.width.toFloat() || at.y !in 0f..canvas.height.toFloat()) continue
            canvas.drawCircle(at.x, at.y, 3f * density, caption)
            if (placed.none { it.distance(at) < 48 * density }) {
                canvas.drawText(name, at.x, at.y + 19 * density, caption)
                placed += at
            }
        }
        return pin
    }
}

/** Never request a remote style in the offline, native-only tilted view. */
internal fun localStreetStyle(dark: Boolean): String {
    val paper = if (dark) "#17252C" else "#E8EFEF"
    val road = if (dark) "#484F50" else "#FEFEFD"
    val lines = SampleScene.blocks.joinToString(",") { line ->
        line.joinToString(",", "[", "]") { "[${it.longitude},${it.latitude}]" }
    }
    return """{"version":8,"sources":{"local":{"type":"geojson","data":{"type":"MultiLineString","coordinates":[$lines]}}},
        "layers":[{"id":"paper","type":"background","paint":{"background-color":"$paper"}},
        {"id":"blocks","type":"line","source":"local","paint":{"line-color":"$road","line-width":5}}]}"""
}

/** The integer-pixel fake is independent of the Baidu SDK, including its auth and coordinate APIs. */
@SuppressLint("ViewConstructor") // Programmatic surface, requires the owning page's frame callbacks.
internal class SampleStreet(
    context: Context,
    private val art: SampleArt,
    private val events: SurfaceEvents,
    private val simulateTimeout: Boolean,
) : View(context), SampleSurface {
    override val view get() = this
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val dots = DashPathEffect(floatArrayOf(1f, 10 * resources.displayMetrics.density), 0f)
    private var command: Frame? = null
    private var reported: Frame? = null
    private var snapshot: CameraSnapshot? = null

    override fun apply(frame: Frame, snapshot: CameraSnapshot, correction: Alignment?) {
        command = frame
        this.snapshot = snapshot
        invalidate()
    }

    override fun project(point: GeoPoint): ScreenPoint? = snapshot?.camera?.project?.invoke(point)?.let {
        ScreenPoint(round(it.x), round(it.y))
    }

    override fun onDraw(canvas: Canvas) {
        val frame = command ?: return
        val target = snapshot ?: return
        val layout = target.camera.layout
        canvas.drawColor(art.streetPaper)
        fun line(points: List<GeoPoint>) {
            path.reset()
            points.forEachIndexed { i, point ->
                val at = project(point) ?: return
                if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            canvas.drawPath(path, paint)
        }
        paint.color = art.road
        paint.strokeWidth = 9 * layout.density
        SampleScene.blocks.forEach(::line)
        if (art.page == null) {
            paint.color = art.colors.way
            paint.strokeWidth = 5 * layout.density
            SampleScene.walk.forEach {
                paint.pathEffect = if (it.dotted) dots else null
                line(it.points)
            }
            paint.pathEffect = null
            val pin = project(SampleScene.stop.coordinate) ?: return
            canvas.drawBitmap(art.icon, pin.x - art.icon.width / 2f, pin.y - art.icon.height / 2f, null)
        }
        if (!simulateTimeout && reported != frame && width == layout.width && height == layout.height) {
            reported = frame
            val proof = RenderProof(true, true, true, true, true, target.measure(::project))
            post { if (command == frame) events.rendered(frame, proof) }
        }
    }

    override fun destroy() {
        command = null
        reported = null
        snapshot = null
    }
}
