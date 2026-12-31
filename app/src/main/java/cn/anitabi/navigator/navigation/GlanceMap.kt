package cn.anitabi.navigator.navigation

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.model.requiresBaiduTiles
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.map.MapLibreRuntime
import cn.anitabi.navigator.ui.navigation.activeLeg
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshot
import org.maplibre.android.snapshotter.MapSnapshotter
import kotlin.math.cos
import kotlin.math.log2

/**
 * The full map is stopped in the background. Only the expanded panel asks for a still;
 * the GPS marker and upcoming part of the route continue moving independently of tile loading.
 */
internal class GlanceMap(context: Context, private val palette: OverlayPalette) : View(context) {
    private val density = resources.displayMetrics.density
    private val dark = Color.luminance(palette.surface) < .4
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = Rect()
    private val path = Path()
    private val cursor = Path().apply {
        moveTo(0f, -11f)
        lineTo(9f, 9f)
        lineTo(0f, 5f)
        lineTo(-9f, 9f)
        close()
    }
    private val pixelPoint = PointF()
    private var line = RouteLine(emptyList())
    private var maneuver: GeoPoint? = null
    private var state: NavigationRuntimeState? = null
    private var snapshotter: MapSnapshotter? = null
    private var still: MapSnapshot? = null
    private var centered: GeoPoint? = null
    private var closed = false
    private var lastRequest = 0L
    private var awaiting = false
    private var leg: TourLeg? = null
    private var metersPerPixel = 1.0

    val hasMapContent get() = !closed && leg != null

    fun release() {
        closed = true
        clearLeg()
    }

    private fun clearLeg() {
        state = null
        leg = null
        maneuver = null
        line = RouteLine(emptyList())
        discard()
        invalidate()
    }

    private fun discard() {
        val pending = snapshotter
        snapshotter = null
        pending?.cancel()
        still = null
        centered = null
        awaiting = false
        lastRequest = 0L
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        discard()
        state?.let(::follow)
    }

    fun follow(reading: NavigationRuntimeState) {
        if (closed) return
        // No snapshot, projected turn marker or even untextured schematic for a Baidu leg.
        val part = reading.glanceMapLeg() ?: return clearLeg()
        state = reading
        if (leg !== part) {
            leg = part
            line = RouteLine(part.geometry)
            discard()
        }
        val cue = reading.guidance
        val ahead = cue?.distanceMeters
        val position = reading.routePosition
        maneuver = if (ahead != null && position != null && cue.turn != null && cue.turn != TurnKind.STRAIGHT &&
            cue.isInstructionAhead && position.offsetMeters <= 40 && !reading.isLocationLost && !reading.isLocationStale
        ) line.pointAt(position.alongMeters + ahead) else null
        invalidate()
        if (width == 0 || height == 0) return
        val target = reading.currentLocation ?: reading.routePosition?.point ?: part.from
        val span = if (part.transit != null) 860.0 else ((reading.guidance?.distanceMeters ?: 85.0) * 2.8).coerceIn(170.0, 480.0)
        val now = SystemClock.elapsedRealtime()
        val delta = centered?.let { TourOptimizer.haversineMeters(it, target) } ?: Double.MAX_VALUE
        if (still != null && delta < span / 8 && span / (metersPerPixel * height) in .65..1.55) return
        if (awaiting && now - lastRequest > 12_000) discard()
        if (awaiting || lastRequest != 0L && now - lastRequest < 4_000L) return
        lastRequest = now
        if (!MapLibreRuntime.isRendererSupported(context)) return
        runCatching {
            MapLibreRuntime.ensure(context)
            val resolution = span / height
            val zoom = log2(40_075_016.686 * cos(Math.toRadians(target.latitude)) / (512 * resolution))
            val camera = CameraPosition.Builder().target(target.latLng()).zoom(zoom.coerceIn(3.0, 19.0)).build()
            val renderer = snapshotter?.also { it.setCameraPosition(camera) } ?: MapSnapshotter(
                context, MapSnapshotter.Options(width, height)
                    .withStyleBuilder(Style.Builder().fromJson(MapLibreRuntime.snapshotStyle(context, dark)))
                    .withCameraPosition(camera)
                    .withLocalIdeographFontFamily("sans-serif")
                    .withAttribution(true).withLogo(false),
            ).also { snapshotter = it }
            awaiting = true
            renderer.start({ result ->
                if (renderer === snapshotter && !closed) {
                    still = result
                    centered = target
                    metersPerPixel = resolution
                    awaiting = false
                    invalidate()
                }
            }, { if (renderer === snapshotter) awaiting = false })
        }.onFailure { awaiting = false }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(palette.secondarySurface)
        val reading = state ?: return
        val part = leg ?: return
        val origin = reading.currentLocation ?: reading.routePosition?.point ?: part.from
        val image = still?.takeIf { centered?.let { c -> TourOptimizer.haversineMeters(c, origin) < metersPerPixel * height * .43 } == true }
        if (image != null) {
            bounds.set(0, 0, width, height)
            canvas.drawBitmap(image.bitmap, null, bounds, null)
        }
        val scale = (if (part.transit != null) 860.0 else 240.0) / height.coerceAtLeast(1)
        fun pixel(p: GeoPoint): PointF {
            if (image != null) {
                val raw = image.pixelForLatLng(p.latLng())
                pixelPoint.set(raw.x * width / image.bitmap.width, raw.y * height / image.bitmap.height)
                return pixelPoint
            }
            val x = (p.longitude - origin.longitude) * 111_320 * cos(Math.toRadians(origin.latitude))
            val y = (p.latitude - origin.latitude) * -111_320
            pixelPoint.set(width / 2f + (x / scale).toFloat(), height / 2f + (y / scale).toFloat())
            return pixelPoint
        }
        val geometry = line.points
        val index = reading.routePosition?.segmentIndex ?: 0
        if (geometry.size >= 2) {
            path.rewind()
            val start = (index - 24).coerceIn(0, geometry.lastIndex)
            for (i in start..minOf(index + 180, geometry.lastIndex)) {
                val pt = pixel(geometry[i])
                if (i == start) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 7f * density
            paint.color = Color.WHITE
            canvas.drawPath(path, paint)
            paint.strokeWidth = 4f * density
            paint.color = Color.rgb(28, 105, 208)
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        maneuver?.let {
            val point = pixel(it)
            paint.color = Color.WHITE
            canvas.drawCircle(point.x, point.y, 7f * density, paint)
            paint.color = Color.rgb(0, 84, 82)
            canvas.drawCircle(point.x, point.y, 5f * density, paint)
        }
        val available = reading.currentLocation != null && !reading.isLocationLost && !reading.isLocationStale
        if (available) {
            val point = pixel(origin)
            canvas.save()
            canvas.translate(point.x, point.y)
            canvas.scale(density, density)
            paint.color = Color.WHITE
            canvas.drawCircle(0f, 0f, 13f, paint)
            paint.color = Color.rgb(20, 86, 194)
            val heading = reading.routePosition?.takeIf { it.offsetMeters < 40 && !reading.isExactLocationMissing }?.bearingDegrees
            if (heading != null) {
                canvas.rotate(heading)
                canvas.drawPath(cursor, paint)
            } else canvas.drawCircle(0f, 0f, 8f, paint)
            canvas.restore()
        }
        if (image == null || !available) {
            paint.textSize = 11f * density
            paint.color = palette.text
            canvas.drawText(if (!available) "定位中" else "路线示意", 10f * density, 21f * density, paint)
        }
    }

    private fun GeoPoint.latLng() = LatLng(latitude, longitude)
}

internal fun NavigationRuntimeState.glanceMapLeg(): TourLeg? =
    plan?.let { activeLeg(it, this) }?.takeUnless { it.requiresBaiduTiles }
