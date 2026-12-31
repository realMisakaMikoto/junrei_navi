package cn.anitabi.navigator.ui.basemap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.RouteColors
import kotlin.math.round

/** No camera, touch, overlay or listener type crosses from one SDK into the other. */
internal interface SampleSurface {
    val view: View
    fun apply(frame: Frame, snapshot: CameraSnapshot, correction: Alignment?)
    fun project(point: GeoPoint): ScreenPoint?
    fun tapSource(point: ScreenPoint): Boolean = false
    fun destroy()
}

internal interface SurfaceEvents {
    fun rendered(frame: Frame, proof: RenderProof)
    fun failed(frame: Frame)
    fun sources(frame: Frame)
}

/** A page supplies only its own overlay. Each renderer owns and retires its private resources.
 * Preparing may suspend. The deck cancels it on replacement and checks the frame again before commit.
 */
internal interface PageOverlay {
    fun global(map: org.maplibre.android.maps.MapLibreMap, style: org.maplibre.android.maps.Style): () -> Unit = {}
    suspend fun prepare(frame: Frame, camera: BusinessCamera, surface: SampleSurface) = Unit
    fun draw(canvas: Canvas, view: MapLease, camera: BusinessCamera, surface: SampleSurface)
    fun tap(at: ScreenPoint, long: Boolean): Boolean
    fun release(view: MapLease) = Unit
}

internal data class SampleArt(val dark: Boolean, val colors: RouteColors, val icon: Bitmap, val page: PageOverlay? = null) {
    val overviewPaper get() = if (dark) "#17252C" else "#E8EFEF"
    val streetPaper get() = if (dark) 0xff29271f.toInt() else 0xfff3ecdb.toInt()
    val road get() = if (dark) 0xff484f50.toInt() else 0xfffefefd.toInt()
    val ink get() = if (dark) 0xffe5ede9.toInt() else 0xff28413f.toInt()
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
