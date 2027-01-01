package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.graphics.Point
import androidx.core.view.doOnLayout
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import com.baidu.mapapi.map.BaiduMap
import com.baidu.mapapi.map.BaiduMapOptions
import com.baidu.mapapi.map.BMThemeMode
import com.baidu.mapapi.map.LogoPosition
import com.baidu.mapapi.map.MapStatus
import com.baidu.mapapi.map.MapStatusUpdateFactory
import com.baidu.mapapi.map.TextureMapView
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.utils.CoordinateConverter
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.roundToInt

/** A live build always supplies this contract, including when credentials or coverage are absent. */
internal interface ReviewedTrial {
    suspend fun coverage(): ViewportCoverage
    fun authorize(camera: BusinessCamera?, offlineRevision: Int? = null)
    val access: Access
    val globalRights: GlobalRights
    val globalToken: ApiKey?
    val projection: StreetProjection
    fun permits(snapshot: CameraSnapshot, zoom: Float, anchor: ScreenPoint): Boolean
}

/** This check must run even before shared SDK authentication, and again after it returns. */
internal fun ReviewedTrial.initialZoom(snapshot: CameraSnapshot): Float {
    val rights = access
    check(rights.enabled && rights.consent == true && rights.channelAllowed && rights.keyBound &&
        rights.requestsBounded && rights.online && !rights.hasMaps && rights.sdkAvailable &&
        snapshot.scene != Scene.PICK_EMPTY && snapshot.scene in rights.scenes)
    check(snapshot.streetPoseSupported)
    val zoom = projection.initial(snapshot)
    check(zoom.isFinite() && permits(snapshot, zoom, snapshot.pixel))
    return zoom
}

/** Only WGS-84 control points enter this adapter. An SDK LatLng is already in its display CRS. */
@JvmInline
private value class BdDisplay(val value: LatLng)

/** Per-host counts only. No map content, API replies, coordinates or tokens. */
internal class NativeFrames {
    var loaded = 0
    var issued = 0
    var resumedInPlace = 0
    var rendered = 0
    var drawn = 0
    var valid = 0
    var invalid = 0
    var tile = 0
    var firstFrame = 0
    var dataError = 0
    var mismatch = 0
    var matched = 0
    var corrected = 0
    var rechecked = 0
    var released = 0
    var loadMs = -1L
    var tileMs = -1L
    var renderMs = -1L
    var lastAlignment: Alignment? = null
}

internal class BaiduStreetSurface(
    context: Context,
    initial: CameraSnapshot,
    art: SampleArt,
    private var events: SurfaceEvents?,
    private var trial: ReviewedTrial,
    private var stats: NativeFrames,
) : SampleSurface {
    // The stand-alone single-map sample is never lent to a page. In particular the
    // shared texture must not keep an old SampleArt (and its overlay, state and page).
    private val sample = art.takeIf { it.page == null }
    private val createdAt = android.os.SystemClock.elapsedRealtime()
    private fun age() = android.os.SystemClock.elapsedRealtime() - createdAt
    private val controls = object : LinkedHashMap<GeoPoint, BdDisplay>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GeoPoint, BdDisplay>?) = size > 4096
    }

    private fun display(point: GeoPoint) = controls.getOrPut(point) {
        BdDisplay(requireNotNull(CoordinateConverter().from(CoordinateConverter.CoordType.GPS)
            .coord(LatLng(point.latitude, point.longitude)).convert()))
    }

    private fun status(snapshot: CameraSnapshot, zoom: Float, at: ScreenPoint): MapStatus {
        check(snapshot.streetPoseSupported)
        check(zoom.isFinite() && trial.permits(snapshot, zoom, at))
        return MapStatus.Builder().target(display(snapshot.anchor).value)
            .targetScreen(Point(at.x.roundToInt(), at.y.roundToInt())).zoom(zoom)
            // An eastward bearing turns the ground counterclockwise. The SDK stores
            // whole degrees. Verify the echo and four projected controls after dispatch.
            .rotate(snapshot.camera.position.bearing.roundToInt().mod(360).toFloat()).overlook(0f).build()
    }

    private var anchor = initial.pixel
    private var zoom = trial.initialZoom(initial)
    private var requested = status(initial, zoom, anchor)
    override val view = TextureMapView(context, BaiduMapOptions().mapStatus(requested)
        .compassEnabled(false).scrollGesturesEnabled(false).rotateGesturesEnabled(false)
        .zoomGesturesEnabled(false).overlookingGesturesEnabled(false)
        .scaleControlEnabled(false).zoomControlsEnabled(false).logoPosition(LogoPosition.logoPostionleftTop))
    private val map = view.map
    val routeLines = if (art.page != null) {
        BaiduRouteLines(map, initial.camera.layout.density) { display(it).value }
    } else null
    private var removeSample: (() -> Unit)? = null
    @Volatile private var current: Frame? = null
    private var snapshot = initial
    var sentCamera = initial.camera
        private set
    private var loaded = false
    private var installed = false
    @Volatile private var destroyed = false
    @Volatile private var epoch = 0L
    @Volatile var paused = false
        private set
    @Volatile private var validData: Boolean? = null
    // Moving the camera does not replace the texture underneath the route. Keep
    // its last successful proof until invalid data, a failed alignment or disposal.
    private var lastAligned: Frame? = null
    // A page lease never crosses the handoff. Only a fully matched physical pose can.
    private var pausedPose: CameraSnapshot? = null

    /** Only for drawing on the committed view. Never authorizes input, a query or a handoff. */
    fun hasVisibleTiles(lease: MapLease): Boolean =
        !destroyed && !paused && validData != false && current?.view === lease && lastAligned?.view === lease

    fun hasTilesFor(lease: MapLease): Boolean = hasVisibleTiles(lease) && lastAligned == current
    private var firstTile = false
    @Volatile private var issued: Frame? = null
    @Volatile private var rendered: Frame? = null
    private var pendingRead: Runnable? = null
    private var renderFinished = false
    private var appliedPadding: DiscoveryMapPadding? = null
    private var requireDraw = false
    override val copyright: String? get() = if (loaded && !destroyed) map.mapCopyrightInfo else null
    override val approval: String? get() = if (loaded && !destroyed) map.mapApprovalNumber else null

    fun stillPermitted() = !destroyed && !paused && trial.permits(snapshot, zoom, anchor)

    /** Hold the existing native layers, never a captured image. Invalidate commands first
     * so a pending layout, projection read or SDK draw cannot certify the resumed view. */
    fun pauseStreet(lease: MapLease): Boolean {
        if (sample != null || !hasVisibleTiles(lease) || sentCamera != snapshot.camera ||
            map.mapStatus?.let(::mismatch) != 0) return false
        cancelRead()
        pausedPose = snapshot.takeIf { lastAligned == current }
        paused = true
        epoch++
        current = null
        issued = null
        rendered = null
        requireDraw = true
        view.isEnabled = false
        view.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.onPause()
        return true
    }

    /** Detached page, still attached window. No old coordinates, overlay callbacks or
     * projection cache may become controls for a new owner. */
    fun unbind() {
        check(paused && !destroyed)
        events = null
        lastAligned = null
        routeLines?.clear()
        controls.clear()
    }

    fun bind(events: SurfaceEvents, trial: ReviewedTrial, stats: NativeFrames) {
        check(paused && !destroyed && this.events == null)
        this.events = events
        this.trial = trial
        this.stats = stats
    }

    init {
        map.uiSettings.setAllGesturesEnabled(false)
        map.setIndoorEnable(false)
        map.setBuildingsEnabled(false)
        map.set3DModelEnable(false)
        if (art.dark) map.setMapThemeMode(BMThemeMode.MapThemeModeDark)
        map.setOnMapLoadedCallback {
            if (!destroyed && !loaded) runCatching {
                loaded = true
                stats.loadMs = age()
                stats.loaded++
                install()
                send()
            }.onFailure { current?.let { events?.failed(it) } }
        }
        map.setOnFirstFrameDrawListener { view.post { if (!destroyed) stats.firstFrame++ } }
        // RenderFinished signals full map readiness, while DrawFrame names the pose of later
        // frames. The SDK does not necessarily emit another RenderFinished for a correction.
        map.setOnMapRenderCallbadk {
            val generation = epoch
            val frame = issued
            view.post {
                if (!destroyed && !paused && generation == epoch) {
                    if (!renderFinished) stats.renderMs = age()
                    renderFinished = true
                    stats.rendered++
                    if (!requireDraw && frame != null && frame == issued && frame == current) rendered = frame
                    finish()
                }
            }
        }
        map.setOnMapDrawFrameCallback(object : BaiduMap.OnMapDrawFrameCallback {
            @Deprecated("Legacy OpenGL callback")
            override fun onMapDrawFrame(gl: GL10?, status: MapStatus?) = Unit

            override fun onMapDrawFrame(status: MapStatus?) {
                val frame = issued ?: return
                if (status == null || rendered == frame) return
                view.post {
                    if (destroyed || frame != issued || frame != current) return@post
                    stats.drawn++
                    if (mismatch(status) == 0) {
                        requireDraw = false
                        rendered = frame
                        finish()
                    }
                }
            }
        })
        map.setOnMapTileLoadedCallback {
            if (!destroyed && !paused) {
                val generation = epoch
                view.post {
                    if (destroyed || paused || epoch != generation) return@post
                    stats.tile++
                    if (!firstTile) stats.tileMs = age()
                    firstTile = true
                    finish()
                }
            }
        }
        map.setOnMapRenderValidDataListener { valid, code, _ ->
            if (!destroyed && !paused) {
                val failed = current
                view.post {
                    if (destroyed || paused || failed == null || failed != current) return@post
                    validData = valid
                    if (valid) {
                        stats.valid++
                        finish()
                    } else {
                        stats.invalid++
                        stats.dataError = code
                        lastAligned = null
                        routeLines?.clear()
                        events?.failed(failed, Reason.TILES)
                    }
                }
            }
        }
        view.onResume()
    }

    private fun install() {
        val art = sample
        if (art == null) {
            // The page's batch is installed after the SDK render callback, before the deck commits.
            installed = true
            return
        }
        removeSample = requireNotNull(art.example).native(map, art, snapshot.camera.layout.density) { display(it).value }
        installed = true
    }

    override fun apply(frame: Frame, snapshot: CameraSnapshot, correction: Alignment?) {
        cancelRead()
        // A stationary return retains the last calibrated anchor and scale. It still
        // needs a fresh grant, matching SDK draw, projection check and page artwork.
        val previous = pausedPose
        pausedPose = null
        // The restored page has its own camera counter. Check every physical field,
        // layout version, scene and anchor, then take a fresh grant and draw.
        val resumeHere = paused && correction == null && previous != null &&
            snapshot.camera.position == previous.camera.position && snapshot.camera.layout == previous.camera.layout &&
            snapshot.copy(camera = previous.camera) == previous && trial.permits(snapshot, zoom, anchor)
        if (!resumeHere && correction == null) {
            anchor = snapshot.pixel
            zoom = trial.initialZoom(snapshot)
        } else if (correction != null) {
            stats.corrected++
            anchor = ScreenPoint(anchor.x + correction.dx, anchor.y + correction.dy)
            zoom += correction.zoomCorrection
        }
        requested = status(snapshot, zoom, anchor)
        current = frame
        issued = null
        rendered = null
        this.snapshot = snapshot
        if (loaded) send(resumeHere) else view.doOnLayout {
            val size = snapshot.camera.layout
            if (current == frame && it.isAttachedToWindow && it.width == size.width && it.height == size.height &&
                stillPermitted()) events?.streetLaidOut(frame)
        }
    }

    // Some TextureView implementations do not repaint a stationary map on resume.
    // Reissue just this authorized pose once if the SDK has not produced a draw.
    private val redraw = Runnable {
        val frame = issued ?: return@Runnable
        if (!destroyed && !paused && current == frame && rendered != frame) {
            runCatching { send() }.onFailure { events?.failed(frame) }
        }
    }

    private fun send(resumeHere: Boolean = false) {
        val frame = current ?: return
        view.doOnLayout {
            val layout = snapshot.camera.layout
            if (destroyed || frame != current || !installed || !view.isAttachedToWindow ||
                view.width != layout.width || view.height != layout.height ||
                !trial.permits(snapshot, zoom, anchor)) return@doOnLayout
            if (paused) {
                val stationary = resumeHere && appliedPadding == layout.padding && map.mapStatus?.let(::mismatch) == 0
                paused = false
                if (stationary) {
                    // Same verified physical camera, now named by this page's version.
                    sentCamera = snapshot.camera
                    issued = frame
                }
                view.onResume()
                if (stationary) {
                    stats.resumedInPlace++
                    view.postDelayed(redraw, 250L)
                    finish()
                    return@doOnLayout
                }
            }
            if (appliedPadding != layout.padding) {
                val p = layout.padding
                map.setViewPadding(p.left, p.top, p.right, p.bottom)
                appliedPadding = p
            }
            if (!trial.permits(snapshot, zoom, anchor)) return@doOnLayout
            map.setMapStatus(MapStatusUpdateFactory.newMapStatus(requested))
            sentCamera = snapshot.camera
            issued = frame
            stats.issued++
            finish()
        }
    }

    /** SDK 9.0.4 can deliver a first-tile callback without a positive valid-data callback.
     * A negative signal always wins. Source readiness is scoped to this view, rendered to this
     * command. Neither onMapLoaded nor a bare render callback proves that tiles are present. */
    private fun finish(previous: Alignment? = null, rechecking: Boolean = false) {
        val frame = issued ?: return
        if (current != frame || destroyed || !loaded || !installed || validData == false ||
            (!firstTile && validData != true)) return
        // On a slow texture, loaded data may arrive seconds before even the first
        // draw. This only reports progress. All frame checks below are still required.
        events?.awaitingRender(frame)
        if (pendingRead != null || rendered != frame) return
        val actual = map.mapStatus ?: return
        if (!trial.permits(snapshot, zoom, anchor)) return
        stats.mismatch = mismatch(actual)
        if (stats.mismatch != 0) {
            rendered = null
            return
        }
        if (!renderFinished || validData == false) return
        val measurement = snapshot.measure(::project)
        stats.lastAlignment = measurement
        if (!trial.projection.usableReading(snapshot, zoom, anchor, measurement, previous)) {
            // Re-read local projections once after the display advances. A stale reading
            // after that needs a new SDK draw. Neither path submits a new camera or resets
            // the coordinator's original deadline.
            if (rechecking) {
                rendered = null
                return
            }
            val read = Runnable {
                if (destroyed || frame != issued || frame != current) return@Runnable
                pendingRead = null
                stats.rechecked++
                finish(measurement, rechecking = true)
            }
            pendingRead = read
            view.postOnAnimation(read)
            return
        }
        issued = null
        view.removeCallbacks(redraw)
        stats.matched++
        lastAligned = frame.takeIf { measurement?.acceptable == true }
        measurement?.let { trial.projection.observe(snapshot, actual.zoom, it) }
        events?.rendered(frame, RenderProof(true, true, true, true, true, measurement))
    }

    private fun cancelRead() {
        view.removeCallbacks(redraw)
        pendingRead?.let(view::removeCallbacks)
        pendingRead = null
    }

    private fun mismatch(actual: MapStatus): Int {
        val layout = snapshot.camera.layout
        return (if (view.width != layout.width || view.height != layout.height) 1 else 0) or
            (if (!actual.zoom.isFinite() || abs(actual.zoom - requested.zoom) >= .02f) 2 else 0) or
            (if (!actual.overlook.isFinite() || abs(actual.overlook) >= .1f || !actual.rotate.isFinite() ||
                abs((actual.rotate - requested.rotate + 540f).mod(360f) - 180f) >= .1f) 4 else 0) or
            (if (actual.target == null || !actual.target.latitude.isFinite() || !actual.target.longitude.isFinite() ||
                abs(actual.target.latitude - requested.target.latitude) >= .00001 ||
                abs(actual.target.longitude - requested.target.longitude) >= .00001) 8 else 0)
    }

    override fun project(point: GeoPoint): ScreenPoint? =
        if (paused || destroyed) null else map.projection?.toScreenLocation(display(point).value)
            ?.let { ScreenPoint(it.x.toFloat(), it.y.toFloat()) }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        events = null
        cancelRead()
        pausedPose = null
        lastAligned = null
        issued = null
        current = null
        map.setOnMapLoadedCallback(null)
        map.setOnMapDrawFrameCallback(null)
        map.setOnFirstFrameDrawListener(null)
        map.setOnMapTileLoadedCallback(null)
        map.setOnMapRenderCallbadk(null)
        map.setOnMapRenderValidDataListener(null)
        routeLines?.clear()
        map.clear()
        controls.clear()
        removeSample?.invoke()
        removeSample = null
        if (!paused) view.onPause()
        view.onDestroy()
        stats.released++
    }
}
