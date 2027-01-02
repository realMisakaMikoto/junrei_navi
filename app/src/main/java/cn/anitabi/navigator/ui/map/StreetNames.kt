package cn.anitabi.navigator.ui.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Use Android's system font for street labels. MapLibre has already selected the visible features
 * and their zoom levels. This also works with graphics drivers that omit the glyph texture.
 */
internal class StreetNames(private val host: MapView, private val map: MapLibreMap, private val dark: Boolean) : View(host.context) {
    private class Name(val point: PointF, val text: String, val angle: Float, val level: Int)
    private val scale = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; strokeJoin = Paint.Join.ROUND }
    private val labels = mutableListOf<Name>()
    private val bounds = mutableListOf<RectF>()
    var blocked: List<RectF> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            queue()
        }
    private var waitingForTiles = true
    private var moving = false
    private var touching = false
    private var pending = false
    private val idle = MapLibreMap.OnCameraIdleListener { moving = false; queue() }
    private val motion = MapLibreMap.OnCameraMoveListener {
        moving = true
        pending = false
        waitingForTiles = true
        if (labels.isNotEmpty()) {
            labels.clear()
            invalidate()
        }
        removeCallbacks(redraw)
    }
    private val render = MapView.OnDidFinishRenderingMapListener { complete ->
        if (!complete) waitingForTiles = true
        if (complete && waitingForTiles && !moving) {
            waitingForTiles = false
            queue()
        }
    }
    private val redraw = Runnable {
        pending = false
        if (isAttachedToWindow) runCatching { readLabels() }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        host.addView(this, 1, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        host.addOnDidFinishRenderingMapListener(render)
        map.addOnCameraIdleListener(idle)
        map.addOnCameraMoveListener(motion)
        queue()
    }

    fun release() {
        removeCallbacks(redraw)
        host.removeOnDidFinishRenderingMapListener(render)
        map.removeOnCameraIdleListener(idle)
        map.removeOnCameraMoveListener(motion)
        host.removeView(this)
    }

    // A rendered-feature query can wait on the renderer long enough for a short press to
    // become a long press. Let the SDK receive the whole gesture and confirm the tap first.
    fun onTouch(down: Boolean) {
        touching = down
        if (!pending) return
        if (down) removeCallbacks(redraw) else queue(ViewConfiguration.getDoubleTapTimeout().toLong())
    }

    private fun queue(delay: Long = 120L) {
        if (moving) return
        pending = true
        if (touching) return
        removeCallbacks(redraw)
        // A complete frame queues a prompt read. Keep a fallback for partially offline maps.
        postDelayed(redraw, if (waitingForTiles) 600L else delay)
    }

    private fun pixel(point: Point): PointF =
        map.projection.toScreenLocation(LatLng(point.latitude(), point.longitude()))

    private fun readLabels() {
        val bars = androidx.core.view.ViewCompat.getRootWindowInsets(this)
            ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        val screen = RectF(0f, (bars?.top ?: 0).toFloat(), width.toFloat(), height.toFloat())
        labels.clear()
        bounds.clear()
        bounds.addAll(blocked)
        val placed = hashSetOf<String>()
        fun take(feature: Feature, level: Int) {
            val words = StreetLabels.text(feature::getStringProperty)?.take(42) ?: return
            if (words in placed || labels.size >= 70) return
            setFont(level)
            val size = paint.measureText(words)
            val geo = feature.geometry()
            val name = if (geo is Point) {
                val p = pixel(geo)
                Name(PointF(p.x, p.y - scale * 11), words, 0f, level)
            } else {
                val pieces = when (geo) {
                    is LineString -> listOf(geo.coordinates())
                    is MultiLineString -> geo.coordinates()
                    else -> return
                }
                var line: Name? = null
                var best = 0f
                for (piece in pieces) {
                    var start = piece.firstOrNull()?.let(::pixel) ?: continue
                    for (next in piece.drop(1).take(160)) {
                        val end = pixel(next)
                        val gap = hypot(start.x - end.x, start.y - end.y)
                        val midpoint = PointF((start.x + end.x) / 2, (start.y + end.y) / 2)
                        if (gap > best && screen.contains(midpoint.x, midpoint.y)) {
                            val angle = Math.toDegrees(atan2(end.y - start.y, end.x - start.x).toDouble()).toFloat()
                            line = Name(midpoint, words, (angle + 270f) % 180f - 90f, level)
                            best = gap
                        }
                        start = end
                    }
                }
                line ?: return
            }
            val angle = Math.toRadians(name.angle.toDouble())
            val x = (kotlin.math.abs(kotlin.math.cos(angle)) * size + kotlin.math.abs(kotlin.math.sin(angle)) * paint.textSize).toFloat() / 2 + scale * 5
            val y = (kotlin.math.abs(kotlin.math.sin(angle)) * size + kotlin.math.abs(kotlin.math.cos(angle)) * paint.textSize).toFloat() / 2 + scale * 4
            val p = name.point
            val box = RectF(p.x - x, p.y - y, p.x + x, p.y + y)
            if (!screen.contains(box) || bounds.any { RectF.intersects(it, box) }) return
            labels += name
            bounds += box
            placed += words
        }
        for ((level, ids) in LAYERS.withIndex()) {
            map.queryRenderedFeatures(screen, *ids).take(130).forEach { take(it, level) }
        }
        invalidate()
    }

    private fun setFont(level: Int) {
        paint.typeface = if (level == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textSize = (if (level == 0) 14f else 12f) * scale
    }

    override fun onDraw(canvas: Canvas) {
        for (name in labels) {
            setFont(name.level)
            canvas.save()
            canvas.translate(name.point.x, name.point.y)
            canvas.rotate(name.angle)
            val y = -(paint.descent() + paint.ascent()) / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.8f * scale
            paint.color = if (dark) Color.rgb(32, 36, 42) else Color.WHITE
            canvas.drawText(name.text, 0f, y, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (name.level == 0) {
                if (dark) Color.rgb(170, 211, 245) else Color.rgb(37, 74, 116)
            } else if (dark) Color.rgb(211, 216, 225) else Color.rgb(76, 86, 95)
            canvas.drawText(name.text, 0f, y, paint)
            canvas.restore()
        }
    }

    private companion object {
        val LAYERS = listOf(arrayOf("stations", "cities", "countries"), arrayOf("regions", "road-names", "towns"), arrayOf("districts", "landmarks"))
    }
}
