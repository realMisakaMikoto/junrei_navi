package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.View
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SampleSettings(
    val padding: DiscoveryMapPadding,
    val enabled: Boolean,
    val consent: Boolean?,
    val selected: Boolean,
    val simulateTimeout: Boolean,
    val scene: Scene = Scene.SAMPLE,
    val anchor: PilgrimagePoint? = SampleScene.stop.takeIf { selected },
    val followLeg: Int? = null,
    val cardMoving: Boolean = false,
)

internal data class SampleStatus(
    val engine: Engine? = null, val reason: Reason = Reason.LOADING, val generation: Long = 0,
    val loading: Boolean = false, val ready: Boolean = false, val elapsed: Long? = null,
)

internal class SampleController(
    context: Context,
    private val container: AppContainer,
    private val art: SampleArt,
    initial: DiscoveryCameraPosition,
    private val onPosition: (DiscoveryCameraPosition) -> Unit,
    private val onStatus: (SampleStatus) -> Unit,
    private val prompt: () -> Unit,
    private val showSources: () -> Unit,
    private val trial: ReviewedTrial? = null,
    global: GlobalFactory = GlobalFactory(::GlobalSurface),
) : SurfaceEvents {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val deck = SampleDeck(context, container, scope, art, trial, this, global)
    private val page = SwitchCoordinator(deck, SystemClock::elapsedRealtime)
    private val density = context.resources.displayMetrics.density
    private val geometry = if (trial != null) trial.geometry else ViewportCoverage.testOnly(listOf(SampleScene.testArea))
    private val margins = trial?.margins ?: Margins(128f * density, 64f * density)
    private var work: Job? = null
    private var settings: SampleSettings? = null
    private var layout: MapLayout? = null
    private var layoutVersion = 0L
    private var revision = 0L
    private var accessVersion = 0L
    private var foreground = false
    private var touching = false
    private var lastCamera: BusinessCamera? = null
    private var down: Frame? = null
    private var following: Int? = null
    private var moved = false
    private var flight = false
    var onMovedByUser: () -> Unit = {}
    var onTouchStart: () -> Unit = {}
    val currentCamera get() = camera()
    val scene get() = settings?.scene
    val overlay get() = art.page
    val inGesture get() = touching
    private var hasMaps: Boolean? = null
    var position = initial.flatPosition()
        private set
    var lastAlignment: Alignment? = null
        private set
    val status get() = SampleStatus(page.active?.view?.engine, page.reason,
        page.candidate?.view?.generation ?: page.active?.view?.generation ?: 0,
        page.candidate != null, page.selectable, page.lastElapsedMs)

    private val tick = Runnable {
        page.tick()
        publish()
    }
    private val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sizeChanged() }

    init {
        deck.addOnLayoutChangeListener(resize)
        deck.gestures = LabGestures(deck, begin = {
            down = page.active?.takeIf(page::accepts)
            touching = true
            moved = false
            onTouchStart()
            work?.cancel()
            page.interrupt()
            publish()
        }, change = { from, to, delta, rotation ->
            if (!moved) {
                moved = true
                onMovedByUser()
            }
            val turn = when (settings?.scene) {
                Scene.SAMPLE, Scene.DISCOVERY -> rotation
                else -> 0f
            }
            camera()?.let { move(it.move(from, to, delta, turn).position) }
        }, end = {
            touching = false
            evaluate()
        }, tap = { at ->
            val started = down
            if (started != null && started.view === page.active?.view && started.version == page.active?.version &&
                page.selectable) deck.confirmedTap(at)
        }, hold = { at ->
            val started = down
            if (!moved && started != null && page.active == started) art.page?.tap(at, true)
        })
    }

    fun configure(value: SampleSettings) {
        val old = settings
        if (value == old) return
        settings = value
        if (old?.enabled != value.enabled || old.consent != value.consent ||
            old.simulateTimeout != value.simulateTimeout || old.scene != value.scene) {
            accessVersion++
            down = null
            following = null
        }
        if (old?.followLeg != value.followLeg) following = null
        deck.simulateTimeout = value.simulateTimeout
        if (!value.enabled || value.consent != true || value.scene == Scene.PICK_EMPTY) stopStreet()
        if (old?.padding != value.padding) sizeChanged() else evaluate()
    }

    private fun stopStreet() {
        work?.cancel()
        following = null
        if (page.active?.view?.engine == Engine.MAINLAND) page.background() else page.interrupt()
        publish()
    }

    private fun sizeChanged() {
        val padding = settings?.padding ?: return
        val w = deck.width
        val h = deck.height
        if (layout?.let { it.width == w && it.height == h && it.padding == padding } == true) return
        if (w <= padding.left + padding.right || h <= padding.top + padding.bottom) {
            layout = null
            work?.cancel()
            page.background()
            publish()
            return
        }
        layout = MapLayout(w, h, padding, density, ++layoutVersion)
        evaluate()
    }

    fun resume() {
        if (foreground) return
        foreground = true
        scope.launch {
            container.offlineLibrary.revision.collect {
                val offline = withContext(Dispatchers.IO) { container.offlineLibrary.hasMaps() }
                if (foreground && hasMaps != offline) {
                    hasMaps = offline
                    if (offline) stopStreet()
                    evaluate()
                }
            }
        }.also { offlineWatch = it }
        evaluate()
    }

    private var offlineWatch: Job? = null
    fun pause() {
        foreground = false
        hasMaps = null
        lastCamera = null
        following = null
        flight = false
        work?.cancel()
        offlineWatch?.cancel()
        deck.removeCallbacks(tick)
        deck.gestures?.cancel()
        touching = false
        down = null
        page.background()
        publish()
    }

    fun close() {
        pause()
        page.close()
        deck.removeOnLayoutChangeListener(resize)
        deck.gestures = null
        deck.onPin = {}
        deck.onStreetCommand = {}
        onTouchStart = {}
        onMovedByUser = {}
        scope.cancel()
    }

    private fun camera() = layout?.let { BusinessCamera(position, it, revision) }

    private fun move(next: DiscoveryCameraPosition, forceGlobal: Boolean = false) {
        position = next
        revision++
        onPosition(next)
        evaluate(forceGlobal)
    }

    /** Every external camera, including each flight leg, goes through the same preflight as gestures. */
    fun place(target: DiscoveryCameraPosition, globalOnly: Boolean = false, animating: Boolean = false) {
        if (globalOnly && page.active?.view?.engine == Engine.MAINLAND) stopStreet()
        flight = animating
        if (touching && settings?.followLeg != null) return
        down = null
        move(target.flatPosition(), forceGlobal = globalOnly)
    }

    fun refresh() = evaluate()

    fun search(target: DiscoveryCameraPosition) {
        deck.gestures?.cancel()
        touching = false
        down = null
        val foreign = target != SampleScene.shanghai && target != SampleScene.overview
        if (foreign && page.active?.view?.engine == Engine.MAINLAND) page.background()
        move(target, forceGlobal = foreign)
    }

    fun zoom(delta: Float) {
        val camera = camera() ?: return
        val centre = camera.layout.content.center
        deck.gestures?.cancel()
        touching = false
        move(camera.move(centre, centre, delta).position)
    }

    fun disable() {
        settings?.let { configure(it.copy(enabled = false)) }
    }

    fun retry() {
        page.retry()
        publish()
    }

    private fun evaluate(forceGlobal: Boolean = false) {
        val camera = camera() ?: return
        val config = settings ?: return
        if (!foreground || hasMaps == null) return
        work?.cancel()
        deck.removeCallbacks(tick)
        val intent = page.interrupt()
        val sweptFrom = lastCamera.takeIf { page.active?.view?.engine == Engine.MAINLAND }
        val busy = touching || flight || config.cardMoving
        val requireGlobal = forceGlobal || flight
        work = scope.launch {
            val coverage = geometry.check(camera, margins, sweptFrom)
            val access = access(config, camera)
            val snapshot = camera.snapshot(config.anchor, camera.position.center.takeIf { config.followLeg != null }, config.scene)
            page.submit(ViewRequest(snapshot, coverage, access, scene = config.scene, interaction = Interaction(
                touching = touching, animating = flight, cardMoving = config.cardMoving, forceGlobal = requireGlobal,
                sameFollowLeg = following != null && following == config.followLeg,
            )), intent)
            if (!page.holdingPrevious) lastCamera = camera
            publish()
            if (busy) return@launch
            // Handler delays use uptime, the coordinator measures elapsed time. An early wake
            // must schedule the remainder even when no other view is live to signal a frame.
            do {
                delay(page.idleRemainingMs)
            } while (page.idleRemainingMs > 0L)
            page.tick()
            publish()
            if (config.enabled && config.consent == null && !access.hasMaps && coverage.entry == Coverage.INSIDE &&
                camera.position.zoom >= 13f && !requireGlobal && config.scene != Scene.PICK_EMPTY) prompt()
        }
    }

    private fun access(config: SampleSettings, camera: BusinessCamera): Access {
        // "Online" and "keyBound" are fake prerequisites for the in-memory simulator only.
        val base = if (trial == null) Access(
            scenes = setOf(config.scene), globalAllowed = true, online = true, channelAllowed = true,
            sdkAvailable = true, keyBound = true, requestsBounded = true, concurrentViewsAllowed = true,
        ) else {
            val online = trial.access.online && !container.isOffline() &&
                deck.context.checkSelfPermission(android.Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
            trial.access.copy(
                keyBound = BuildConfig.BAIDU_API_KEY_CONFIGURED && trial.access.keyBound,
                sdkAvailable = trial.access.sdkAvailable && camera.position.bearing == 0f,
                online = online,
                globalAllowed = hasMaps != null && trial.access.globalAllowed && trial.globalRights.permits(
                    hasToken = trial.globalToken != null, hasMaps = hasMaps == true, online = online,
                ),
            )
        }
        val consent = if (trial == null) config.consent else config.consent == true && base.consent == true
        return base.copy(enabled = config.enabled && (trial == null || base.enabled), consent = consent,
            revision = accessVersion, hasMaps = hasMaps != false || base.hasMaps)
    }

    private var timeout: Job? = null
    private var waiting: Frame? = null
    private fun publish() {
        val pending = page.candidate ?: page.active?.takeIf { page.waitingForFrame }
        if (waiting != pending) {
            waiting = pending
            timeout?.cancel()
            timeout = if (pending == null) null else scope.launch {
                delay(page.remainingMs.coerceAtLeast(1L))
                if (waiting == pending) {
                    page.tick()
                    publish()
                }
            }
        }
        if (page.selectable && page.candidate == null && page.reason in setOf(Reason.STREET, Reason.WIDE, Reason.FOLLOW) &&
            (page.active?.view?.engine == Engine.MAINLAND || page.reason != Reason.STREET)) {
            following = settings?.followLeg
        }
        deck.invalidate()
        onStatus(status)
    }

    override fun rendered(frame: Frame, proof: RenderProof) {
        if (frame != page.active && frame != page.candidate) return
        deck.prepare(frame) { acceptFrame(frame, proof) }
    }

    private fun acceptFrame(frame: Frame, proof: RenderProof) {
        if (frame != page.active && frame != page.candidate) return
        if (frame == page.candidate) lastAlignment = proof.alignment
        page.rendered(frame, proof)
        if (page.candidate == null && !page.waitingForFrame) {
            timeout?.cancel()
            waiting = null
        }
        deck.removeCallbacks(tick)
        deck.postOnAnimation(tick)
    }

    override fun sources(frame: Frame) {
        if (page.accepts(frame)) showSources()
    }

    override fun failed(frame: Frame) {
        if (frame != page.active && frame != page.candidate) return
        page.fail(frame)
        publish()
    }
}

private fun DiscoveryCameraPosition.flatPosition() = copy(
    center = center.copy(latitude = center.latitude.coerceIn(-85.0, 85.0)),
    zoom = zoom.takeIf(Float::isFinite)?.coerceIn(PAGE_MIN_ZOOM, PAGE_MAX_ZOOM) ?: PAGE_MIN_ZOOM,
    bearing = bearing.takeIf(Float::isFinite)?.mod(360f) ?: 0f,
    tilt = 0f,
)
