package cn.anitabi.navigator.ui.basemap

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.isEmpty
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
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
    private val window: MapWindow? = null,
) : FrameLayout(context), MapHost {
    private val textures get() = window ?: this
    private val surfaces = mutableMapOf<MapLease, SampleSurface>()
    private val jobs = mutableMapOf<MapLease, Job>()
    private val preparing = mutableMapOf<MapLease, Job>()
    private val frames = mutableMapOf<MapLease, Pair<Frame, BusinessCamera>>()
    /** Tests can count commands at the last boundary before a view is constructed or moved. */
    var onStreetCommand: (CameraSnapshot) -> Unit = {}
    val owner get() = current
    val nativeStreet get() = surfaces[current] is BaiduStreetSurface
    val verifiedStreet get() = current?.let { lease ->
        (surfaces[lease] as? BaiduStreetSurface)?.let { it.hasTilesFor(lease) && it.stillPermitted() }
    } == true
    // Never hand a route to a candidate, to the global view, or to a retired surface.
    val displayedRouteLines: BaiduRouteLines? get() {
        val lease = current ?: return null
        val street = surfaces[lease] as? BaiduStreetSurface ?: return null
        return street.routeLines?.takeIf { street.hasVisibleTiles(lease) }
    }
    val streetPaused get() = (surfaces[current] as? BaiduStreetSurface)?.paused == true
    val streetView get() = (surfaces[current] as? BaiduStreetSurface)?.view
    val streetCamera get() = (surfaces[current] as? BaiduStreetSurface)?.sentCamera

    fun pauseStreet(): MapLease? {
        val lease = current ?: return null
        val surface = surfaces[lease] as? BaiduStreetSurface ?: return null
        preparing.remove(lease)?.cancel()
        if (!surface.paused && !surface.pauseStreet(lease)) return null
        suspendInput()
        return lease
    }

    fun suspendInput() {
        gestures?.cancel()
        surfaces[current]?.view?.apply {
            isEnabled = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        isEnabled = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun restoreInput() {
        if (streetPaused) return
        val active = surfaces[current] ?: return
        if (active is BaiduStreetSurface && !active.stillPermitted()) return
        active.view.alpha = 1f
        active.view.isEnabled = true
        active.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (isEnabled) return
        isEnabled = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    /** Return only a paused, committed texture. release() still retires the old page's
     * SDK job, frame, layer and lease. The Android parent never changes. */
    fun detachStreet(version: Int): ParkedStreet? {
        val lease = current ?: return null
        val street = surfaces[lease] as? BaiduStreetSurface ?: return null
        if (!street.paused || window == null || street.view.parent !== window) return null
        if ((street.routeLines?.count ?: 0) > 0) street.view.alpha = 0f
        street.unbind()
        surfaces.remove(lease)
        released++
        return ParkedStreet(street, street.sentCamera, version, art.dark)
    }

    fun inheritStreet(frame: Frame, retained: ParkedStreet) {
        check(current == null && frame.view.engine == Engine.MAINLAND)
        val street = retained.surface
        street.bind(events, requireNotNull(trial), nativeFrames)
        surfaces[frame.view] = street
        frames[frame.view] = frame to retained.camera
        current = frame.view
        mounted++
        cover.visibility = GONE
        suspendInput()
    }

    val nativeFrames = NativeFrames()
    val copyright get() = surfaces[current]?.copyright
    val approval get() = surfaces[current]?.approval
    var authCode: Int? = null
        private set
    val visibleCamera get() = frames[current]?.second
    private val cover = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(art.ink)
        setBackgroundColor(art.streetPaper)
        textSize = 14f
    }

    fun coverMessage(status: SampleStatus, layout: MapLayout?) {
        if (current != null || trial == null || layout == null) return
        val padding = layout.padding
        cover.setPadding(padding.left, padding.top, padding.right, padding.bottom)
        val words = when {
            status.loading -> ""
            status.reason in setOf(Reason.TIMEOUT, Reason.TILES, Reason.FAILED, Reason.ALIGNMENT, Reason.OFFLINE,
                Reason.KEY, Reason.SPECIAL) -> when (status.reason) {
                    Reason.OFFLINE -> "网络不可用，恢复连接后会重新检查。"
                    Reason.SPECIAL -> "当前范围未获准显示底图。"
                    else -> "地图加载失败，可重试。"
                }
            else -> ""
        }
        if (words != cover.text) cover.text = words
    }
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
        if (window?.isNotEmpty() == true) cover.visibility = GONE
        suspendInput()
        isClickable = true
        isFocusable = true
        contentDescription = if (art.page == null) "地图，打开一号镜头" else "地图，选择中心位置"
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    // The single-tap confirmation in LabGestures reaches performClick via confirmedTap.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEnabled && !streetPaused) gestures?.touch(event)
        return true
    }

    override fun performClick(): Boolean {
        if (!isEnabled || streetPaused) return false
        super.performClick()
        val page = art.page
        if (page == null) onPin() else visibleCamera?.let { page.tap(it.layout.content.center, false) }
        return true
    }

    fun confirmedTap(point: ScreenPoint) {
        if (!isEnabled || streetPaused || surfaces[current]?.tapSource(point) == true) return
        if (art.page != null) {
            art.page.tap(point, false)
            return
        }
        if (pin?.distance(point)?.let { it <= 24f * resources.displayMetrics.density } == true) performClick()
    }

    override fun mount(frame: Frame, camera: CameraSnapshot) {
        val view = frame.view
        if (current == null) cover.visibility = VISIBLE
        if (view.engine == Engine.MAINLAND) {
            streetMounts++
            onStreetCommand(camera)
        }
        when {
            view.engine == Engine.GLOBAL -> attach(frame, camera, global.create(context, camera, art, events, trial))
            trial == null -> attach(frame, camera, requireNotNull(art.example).street(context, art, events, simulateTimeout))
            else -> {
                trial.initialZoom(camera)
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        container.baiduSdk.use(BaiduUse.STREET, status = { value ->
                            if (view in jobs) authCode = value.removePrefix("auth=").toIntOrNull()
                        }) {
                            if (view !in jobs) return@use
                            authCode = 0
                            attach(frame, camera, BaiduStreetSurface(context, camera, art, events, trial, nativeFrames))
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
        // Never let a retained SDK texture expand into a different, unchecked viewport.
        val size = snapshot.camera.layout
        val params = if (surface is BaiduStreetSurface) LayoutParams(size.width, size.height)
            else LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        textures.addView(surface.view, 0, params)
        surface.apply(frame, snapshot, null)
    }

    override fun apply(frame: Frame, camera: CameraSnapshot, correction: Alignment?) {
        if (frame.view.engine == Engine.MAINLAND) onStreetCommand(camera)
        preparing.remove(frame.view)?.cancel()
        val surface = requireNotNull(surfaces[frame.view])
        if (surface is BaiduStreetSurface && surface.paused &&
            !surface.sentCamera.layout.content.contains(surface.sentCamera.project(camera.camera.position.center))) {
            surface.view.alpha = 0f
        }
        frames[frame.view] = frame to camera.camera
        surface.apply(frame, camera, correction)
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
        if (view.engine == Engine.MAINLAND && trial != null) {
            check(surface is BaiduStreetSurface && surface.hasTilesFor(view) && surface.stillPermitted())
        }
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
        (art.page as? RoutePageOverlay)?.refreshNative()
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
            cover.visibility = if (window?.parked != null) GONE else VISIBLE
            cover.bringToFront()
        }
        surfaces.remove(view)?.let { surface ->
            textures.removeView(surface.view)
            runCatching { surface.destroy() }
            released++
        }
    }

    fun projected(point: GeoPoint) = if (isEnabled) surfaces[current]?.project(point) else null

    fun changeStyle() {
        surfaces.values.filterIsInstance<GlobalSurface>().forEach { it.loadStyle() }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (streetPaused || !isEnabled && current != null) return
        val surface = surfaces[current]
        if (surface == null) {
            if (window == null || window.isEmpty() || cover.isVisible) drawsWithoutMap++
            return
        }
        art.page?.let { layer ->
            val owner = current ?: return
            val camera = frames[owner]?.second ?: return
            layer.draw(canvas, owner, camera, surface)
            return
        }
        pin = art.example?.draw(canvas, surface, resources.displayMetrics.density, caption,
            online = trial != null, global = current?.engine == Engine.GLOBAL)
    }
}
