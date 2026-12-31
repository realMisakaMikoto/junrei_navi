package cn.anitabi.navigator.ui.basemap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.network.baidu.BaiduUse
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

internal fun interface GlobalFactory {
    fun create(context: Context, initial: CameraSnapshot, art: SampleArt, events: SurfaceEvents, trial: ReviewedTrial?): SampleSurface
}

/** New textures render below the sole input owner. The opaque cover is only needed without a valid old map. */
@SuppressLint("ViewConstructor") // Created by AndroidView with a page scope, never inflated from XML.
internal class SampleDeck(
    context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val art: SampleArt,
    private val trial: ReviewedTrial?,
    private val events: SurfaceEvents,
    private val global: GlobalFactory,
) : FrameLayout(context), MapHost {
    private val surfaces = mutableMapOf<MapLease, SampleSurface>()
    private val jobs = mutableMapOf<MapLease, Job>()
    private val preparing = mutableMapOf<MapLease, Job>()
    private val frames = mutableMapOf<MapLease, Pair<Frame, BusinessCamera>>()
    /** Tests can count commands at the last boundary before a view is constructed or moved. */
    var onStreetCommand: (CameraSnapshot) -> Unit = {}
    val owner get() = current
    val visibleCamera get() = frames[current]?.second
    private val cover = View(context).apply { setBackgroundColor(art.streetPaper) }
    private val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = art.ink
        textSize = 13 * resources.displayMetrics.density * resources.configuration.fontScale
        textAlign = Paint.Align.CENTER
    }
    private var current: MapLease? = null
    private var pin: ScreenPoint? = null
    var gestures: LabGestures? = null
    var simulateTimeout = false
    var onPin: () -> Unit = {}
    var mounted = 0
        private set
    var streetMounts = 0
        private set
    var released = 0
        private set
    var drawsWithoutMap = 0
        private set
    val count get() = surfaces.size

    init {
        addView(cover, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        isClickable = true
        isFocusable = true
        contentDescription = if (art.page == null) "地图，打开一号镜头" else "地图，选择中心位置"
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    // The single-tap confirmation in LabGestures reaches performClick via confirmedTap.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures?.touch(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        val page = art.page
        if (page == null) onPin() else visibleCamera?.let { page.tap(it.layout.content.center, false) }
        return true
    }

    fun confirmedTap(point: ScreenPoint) {
        if (surfaces[current]?.tapSource(point) == true) return
        if (art.page != null) {
            art.page.tap(point, false)
            return
        }
        if (pin?.distance(point)?.let { it <= 24f * resources.displayMetrics.density } == true) performClick()
    }

    override fun mount(frame: Frame, camera: CameraSnapshot) {
        val view = frame.view
        if (view.engine == Engine.MAINLAND) {
            streetMounts++
            onStreetCommand(camera)
        }
        when {
            view.engine == Engine.GLOBAL -> attach(frame, camera, global.create(context, camera, art, events, trial))
            trial == null -> attach(frame, camera, SampleStreet(context, art, events, simulateTimeout))
            else -> {
                trial.initialZoom(camera)
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        container.baiduSdk.use(BaiduUse.STREET) {
                            attach(frame, camera, BaiduStreetSurface(context, camera, art, events, trial))
                            awaitCancellation()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        events.failed(frame)
                    } catch (_: LinkageError) {
                        events.failed(frame)
                    }
                }
                jobs[view] = job
                job.start()
            }
        }
    }

    private fun attach(frame: Frame, snapshot: CameraSnapshot, surface: SampleSurface) {
        surfaces[frame.view] = surface
        frames[frame.view] = frame to snapshot.camera
        mounted++
        surface.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        surface.view.isEnabled = false
        addView(surface.view, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        surface.apply(frame, snapshot, null)
    }

    override fun apply(frame: Frame, camera: CameraSnapshot, correction: Alignment?) {
        if (frame.view.engine == Engine.MAINLAND) onStreetCommand(camera)
        preparing.remove(frame.view)?.cancel()
        frames[frame.view] = frame to camera.camera
        requireNotNull(surfaces[frame.view]).apply(frame, camera, correction)
    }

    /** Candidate and active layers are separate. A slow worker cannot publish into a recycled map. */
    fun prepare(frame: Frame, complete: () -> Unit) {
        val layer = art.page ?: return complete()
        val view = frame.view
        val surface = surfaces[view] ?: return
        val (command, camera) = frames[view] ?: return
        if (frame != command) return
        preparing.remove(view)?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                layer.prepare(frame, camera, surface)
                if (frames[view]?.first == frame) complete()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                events.failed(frame)
            } catch (_: LinkageError) {
                events.failed(frame)
            }
        }
        preparing[view] = job
        job.start()
    }

    override fun commit(view: MapLease, previous: MapLease?) {
        val surface = requireNotNull(surfaces[view])
        check(previous == current)
        surfaces[previous]?.view?.apply {
            isEnabled = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        current = view
        pin = null
        cover.visibility = GONE
        surface.view.apply {
            bringToFront()
            isEnabled = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        invalidate()
    }

    override fun release(view: MapLease) {
        preparing.remove(view)?.cancel()
        frames.remove(view)
        art.page?.release(view)
        jobs.remove(view)?.cancel()
        if (view === current) {
            current = null
            pin = null
            cover.visibility = VISIBLE
            cover.bringToFront()
        }
        surfaces.remove(view)?.let { surface ->
            removeView(surface.view)
            runCatching { surface.destroy() }
            released++
        }
    }

    fun projected(point: GeoPoint) = surfaces[current]?.project(point)

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val surface = surfaces[current]
        if (surface == null) {
            drawsWithoutMap++
            return
        }
        art.page?.let { layer ->
            val owner = current ?: return
            val camera = frames[owner]?.second ?: return
            layer.draw(canvas, owner, camera, surface)
            return
        }
        val density = resources.displayMetrics.density
        pin = surface.project(SampleScene.stop.coordinate)
        if (trial != null) return
        pin?.let { canvas.drawText("田子坊", it.x, it.y + 36f * density, caption) }
        if (current?.engine != Engine.GLOBAL) return
        val placed = mutableListOf<ScreenPoint>()
        for ((name, camera) in SampleScene.destinations) {
            if (name == "田子坊") continue
            val at = surface.project(camera.center) ?: continue
            if (at.x !in 0f..width.toFloat() || at.y !in 0f..height.toFloat()) continue
            canvas.drawCircle(at.x, at.y, 3f * density, caption)
            if (placed.none { it.distance(at) < 48 * density }) {
                canvas.drawText(name, at.x, at.y + 19 * density, caption)
                placed += at
            }
        }
    }
}
