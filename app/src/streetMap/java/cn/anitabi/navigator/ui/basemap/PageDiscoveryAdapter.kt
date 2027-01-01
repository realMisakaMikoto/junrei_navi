package cn.anitabi.navigator.ui.basemap

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*
import cn.anitabi.navigator.ui.map.RingVertex
import cn.anitabi.navigator.ui.map.locationBetween
import kotlinx.coroutines.Job

/** One adapter per discovery page. Its WGS-84 commands and callbacks outlive a change of textures. */
internal class PageDiscoveryAdapter(
    private val host: SampleController,
    private val overlay: DiscoveryPageOverlay,
    private val density: Float,
    private val invalidateView: () -> Unit,
) : DiscoveryMapAdapter {
    private var layout: DiscoveryMapLayout? = null
    private var closed = false
    private var moving = true
    private var changing = false
    private var owner: MapLease? = null
    private var idle: () -> Unit = {}
    private var move: () -> Unit = {}
    private var settled: (() -> Unit)? = null
    private var animation: ValueAnimator? = null
    private var checking: Job? = null
    private var cancelFlight: (() -> Unit)? = null
    private val global get() = overlay.global?.takeIf { host.deck.owner?.engine == Engine.GLOBAL }
    override val screenDots get() = overlay.screenDots
    override val maxZoom = PAGE_MAX_ZOOM
    override val minZoom = PAGE_MIN_ZOOM
    override val centresOnContent = true

    override fun displayCoordinate(id: String, source: GeoPoint) = source
    override fun trimCoordinates(ids: Set<String>) = Unit
    override fun camera() = host.position

    override fun project(displayCoordinate: GeoPoint): ScreenPoint =
        host.deck.projected(displayCoordinate) ?: requireNotNull(host.currentCamera).project(displayCoordinate)

    override fun projector(): (GeoPoint) -> ScreenPoint = ::project

    override fun bounds(): DiscoveryGeoBounds {
        global?.let { return it.bounds() }
        val box = host.currentCamera?.footprint(0f) ?: return DiscoveryGeoBounds(-90.0, -180.0, 90.0, 180.0)
        return DiscoveryGeoBounds(box.south, box.west, box.north, box.east)
    }

    // Blank-point picking is a global-only mode. A provider's display point never becomes a GPS point.
    override fun fromScreen(point: ScreenPoint) = global?.fromScreen(point)

    override fun configure(dark: Boolean, padding: DiscoveryMapPadding, width: Int, height: Int) {
        val previous = layout
        layout = DiscoveryMapLayout(padding, width, height)
        if (previous != null && previous.width == width && previous.height == height) {
            val old = previous.padding.content(width, height).center
            val next = padding.content(width, height).center
            if (old != next) {
                val frame = MapLayout(width, height, previous.viewportInsets(), density, 0)
                val shifted = BusinessCamera(camera(), frame, 0).move(next, old).position
                place(shifted)
            }
        }
    }

    override fun listen(
        onIdle: () -> Unit, onMove: () -> Unit, onGesture: () -> Unit, onMarker: (String) -> Unit,
        onMapTap: (ScreenPoint) -> Unit,
    ) {
        idle = onIdle
        move = onMove
        var tookFlight = false
        host.onTouchStart = {
            tookFlight = cancelFlight != null
            if (tookFlight) {
                onGesture()
                stop()
            }
        }
        host.onMovedByUser = {
            settled = null
            if (!tookFlight) onGesture()
            moved()
        }
        overlay.markerTap = onMarker
        overlay.mapTap = onMapTap
    }

    fun moved() {
        if (closed) return
        moving = true
        move()
    }

    fun rendered(status: SampleStatus) {
        if (closed) return
        if (status.reason == Reason.BACKGROUND) {
            if (cancelFlight != null) cancelAnimation()
            // Same lease after resume does not imply the old selectable set, photographs
            // or viewport job still belong to the new frame.
            changing = true
            invalidateView()
            moved()
            return
        }
        if (cancelFlight != null && settled != null && !status.ready && !status.loading &&
            status.reason in setOf(Reason.TIMEOUT, Reason.FAILED, Reason.ALIGNMENT)) {
            // A failed takeoff must not strand the old street frame in a global-only command.
            stop()
            return
        }
        val active = host.deck.owner
        if (status.loading && !changing || active !== owner && !changing) {
            changing = true
            invalidateView()
            moved()
        }
        owner = active
        if (!host.deck.isEnabled && !moving) moved()
        if (status.loading || !status.ready || active == null || animation != null) return
        changing = false
        val callback = settled
        settled = null
        // Consume the command before publishing idle. A pending command suppresses the final
        // camera notification, and a completion callback can itself start the next flight leg.
        callback?.invoke()
        if (moving && !closed && animation == null && host.status.ready && host.deck.owner === active) {
            moving = false
            idle()
        }
    }

    private fun place(at: DiscoveryCameraPosition, done: (() -> Unit)? = null) {
        if (closed) return
        cancelAnimation()
        settled = done
        host.place(at)
    }

    override fun restore(position: DiscoveryCameraPosition, onSettled: () -> Unit) =
        place(position.restoredDiscoveryView(), done = onSettled)

    override fun focus(coordinate: GeoPoint, zoom: Float, content: ScreenRect, minimallyPan: Boolean, onSettled: () -> Unit) {
        val current = host.currentCamera
        if (current == null || !minimallyPan) {
            place(camera().copy(center = coordinate, zoom = zoom), done = onSettled)
        } else {
            val at = current.project(coordinate)
            val delta = focusPan(at, content, true)
            place(current.move(at, ScreenPoint(at.x - delta.x, at.y - delta.y)).position, done = onSettled)
        }
    }

    override fun fit(coordinates: List<GeoPoint>, padding: DiscoveryMapPadding, width: Int, height: Int, onSettled: () -> Unit) {
        if (coordinates.isEmpty() || width <= 0 || height <= 0) return onSettled()
        val content = padding.content(width, height)
        val w = content.right - content.left
        val h = content.bottom - content.top
        val gap = 2f * minOf(w, h) * MapLibreDiscoveryMapAdapter.FIT_MARGIN_FRACTION
        val target = fitPosition(coordinates, (w - gap).toInt(), (h - gap).toInt(), density,
            MapLibreDiscoveryMapAdapter.SINGLE_POINT_ZOOM)
        place(target, done = onSettled)
    }

    override fun resetBearing(onSettled: () -> Unit) = place(camera().copy(bearing = 0f), done = onSettled)

    override fun nudge(coordinate: GeoPoint, content: ScreenRect, onSettled: () -> Unit) {
        // The flat business camera already centres on the content. The final flight frame
        // proved this exact centre, including any projection correction.
        if (camera().center == coordinate && host.status.ready) onSettled()
        else place(camera().copy(center = coordinate), done = onSettled)
    }

    override fun animate(center: GeoPoint, zoom: Float, durationMillis: Int, onFinish: () -> Unit, onCancel: () -> Unit) {
        if (closed) return onCancel()
        cancelAnimation()
        val start = camera()
        val end = start.copy(center = center, zoom = zoom)
        cancelFlight = onCancel
        checking = host.checkLocate(end) { local ->
            if (closed || cancelFlight !== onCancel) return@checkLocate
            val fly = { runAnimation(start, end, durationMillis, !local, onFinish) }
            if (local || host.status.let { it.engine == Engine.GLOBAL && it.ready }) {
                fly()
            } else {
                // No intermediate camera can be sent to a street view on an unchecked path.
                settled = fly
                host.place(start, globalOnly = true)
            }
        }
    }

    private fun runAnimation(
        start: DiscoveryCameraPosition, end: DiscoveryCameraPosition, durationMillis: Int,
        globalOnly: Boolean, onFinish: () -> Unit,
    ) {
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animation = animator
        animator.duration = durationMillis.toLong()
        animator.addUpdateListener {
            if (animation === animator) {
                val fraction = it.animatedFraction
                val pos = start.copy(center = locationBetween(start.center, end.center, fraction),
                    zoom = start.zoom + (end.zoom - start.zoom) * fraction)
                host.place(pos, globalOnly = globalOnly, animating = true)
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (this@PageDiscoveryAdapter.animation !== animator) return
                this@PageDiscoveryAdapter.animation = null
                settled = {
                    cancelFlight = null
                    onFinish()
                }
                // The final viewport is independent of the source used for motion. Do not
                // wait for a second global command before checking it for street coverage.
                host.place(end)
            }
        })
        animator.start()
    }

    override fun stop() {
        val interrupted = cancelFlight != null
        cancelAnimation()
        if (interrupted && !closed) host.place(camera())
    }

    private fun cancelAnimation() {
        settled = null
        checking?.cancel()
        checking = null
        val active = animation
        animation = null
        active?.cancel()
        val cancelled = cancelFlight
        cancelFlight = null
        cancelled?.invoke()
    }

    override fun addDotOverlay(source: DiscoveryDotSource, zIndex: Float, onTile: () -> Unit): DiscoveryDotOverlay {
        // A filter can replace the projected batch at exactly the same camera. Invalidate first,
        // then let the post-render idle publish the matching selection token.
        if (host.deck.owner?.engine == Engine.MAINLAND) moved()
        return overlay.add(source, zIndex, onTile)
    }

    override fun upsert(id: String, coordinate: GeoPoint, title: String, icon: DiscoveryMarkerBitmap, selected: Boolean) =
        overlay.upsert(id, coordinate, title, icon, selected)

    override fun remove(id: String) = overlay.remove(id)
    override fun setUserLocation(displayCoordinate: GeoPoint?, headingDegrees: Float?, density: Float, dark: Boolean,
        approximate: Boolean) = overlay.location(displayCoordinate, headingDegrees, approximate)

    override fun setUserAccuracy(displayCoordinate: GeoPoint?, radiusMeters: Float, dark: Boolean) =
        overlay.accuracy(displayCoordinate, radiusMeters)

    override fun setOutline(rings: List<List<RingVertex>>, colorArgb: Int?, dark: Boolean) =
        overlay.outline(rings, colorArgb)

    /** No screenshot is needed for handoff. Only the active global renderer supports a separate capture. */
    override fun snapshot(onReady: (Bitmap?) -> Unit) {
        val view = host.deck.owner
        val adapter = global ?: return onReady(null)
        adapter.snapshot { onReady(it.takeIf { !closed && host.deck.owner === view }) }
    }

    override fun close() {
        if (closed) return
        closed = true
        stop()
        idle = {}
        move = {}
        host.onMovedByUser = {}
        host.onTouchStart = {}
        overlay.markerTap = {}
        overlay.mapTap = {}
        overlay.owner = null
    }
}

internal fun DiscoveryMapLayout.viewportInsets(): DiscoveryMapPadding {
    val area = padding.content(width, height)
    return DiscoveryMapPadding(area.left.toInt(), area.top.toInt(), width - area.right.toInt(), height - area.bottom.toInt())
}
