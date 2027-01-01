package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import cn.anitabi.navigator.AppContainer
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.ui.map.MemoryShortage
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SampleSettings(
    val padding: DiscoveryMapPadding,
    val enabled: Boolean,
    val consent: Boolean?,
    val simulateTimeout: Boolean,
    val scene: Scene = Scene.SAMPLE,
    val anchor: PilgrimagePoint? = null,
    val followLeg: Int? = null,
    val cardMoving: Boolean = false,
    val navigating: Boolean = false,
    val layersReady: Boolean = true,
)

internal data class SampleStatus(
    val engine: Engine? = null, val reason: Reason = Reason.LOADING, val generation: Long = 0,
    val loading: Boolean = false, val ready: Boolean = false, val elapsed: Long? = null,
    val auth: Int? = null, val copyright: String? = null, val approval: String? = null,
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
    token: cn.anitabi.navigator.security.ApiKey? = null,
    private val trial: ReviewedTrial? = createTrial(context.applicationContext as AnitabiApplication, token),
    global: GlobalFactory = GlobalFactory(::GlobalSurface),
    private val window: MapWindow? = null,
) : SurfaceEvents {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val deck = SampleDeck(context, container, scope, art, trial, this, global, window)
    private val page = SwitchCoordinator(
        deck, firstGlobalMs = if (art.example == null) SwitchCoordinator.COLD_GLOBAL_MS else SwitchCoordinator.TIMEOUT_MS,
        now = SystemClock::elapsedRealtime,
    )
    private val density = context.resources.displayMetrics.density
    private val simulation = if (trial == null) requireNotNull(art.example).coverage() else null
    private val connectivity = if (trial != null) context.getSystemService(ConnectivityManager::class.java) else null
    private var watcher: ConnectivityManager.NetworkCallback? = null
    private var work: Job? = null
    private var settings: SampleSettings? = null
    private var layout: MapLayout? = null
    private var layoutVersion = 0L
    private var revision = 0L
    private var accessVersion = 0L
    private var foreground = false
    private var visible = false
    private var closed = false
    private var pausedRevision: Int? = null
    private var pausedTrip: String? = null
    private var touching = false
    private var pendingQuestion = false
    private var down: Frame? = null
    private val followUpdates = FollowUpdates()
    private val followTick = Runnable {
        if (foreground && !touching && !flight && settings?.followLeg != null && page.selectable && !page.switching) {
            followUpdates.take()?.let { move(it) }
        }
    }
    private var moved = false
    private var flight = false
    private var globalFlight = false
    private var pendingZoomOut = false
    var onMovedByUser: () -> Unit = {}
    var onTouchStart: () -> Unit = {}
    val currentCamera get() = camera()
    val scene get() = settings?.scene
    val overlay get() = art.page
    val inGesture get() = touching
    private var hasMaps: Boolean? = null
    val usingOfflineMaps get() = hasMaps == true
    fun openSources() = showSources()
    private var offlineRevision: Int? = null
    var position = initial.flatPosition()
        private set
    var lastAlignment: Alignment? = null
        private set
    val live get() = trial != null
    val onVerifiedStreet get() = live && foreground && page.selectable &&
        page.candidate == null && hasMaps == false && deck.verifiedStreet

    suspend fun approvedCoverage() = trial?.coverage() ?: ViewportCoverage.unavailable

    val status get() = SampleStatus(page.active?.view?.engine, page.reason,
        page.candidate?.view?.generation ?: page.active?.view?.generation ?: 0,
        page.candidate != null, page.selectable, page.lastElapsedMs, deck.authCode, deck.copyright, deck.approval)

    private val tick = Runnable {
        page.tick()
        publish()
    }
    private val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sizeChanged() }

    init {
        check(BuildConfig.ONLINE_STREETS == live)
        deck.addOnLayoutChangeListener(resize)
        deck.gestures = LabGestures(deck, begin = {
            followUpdates.take()
            down = page.active?.takeIf(page::accepts)
            touching = true
            moved = false
            onTouchStart()
            work?.cancel()
            if (pendingQuestion || !page.press(down)) page.interrupt()
            publish()
        }, change = { from, to, delta, rotation ->
            if (!moved) {
                moved = true
                onMovedByUser()
            }
            val turn = when (settings?.scene) {
                // Ignore incidental twist. Only the guidance camera turns a live street map.
                Scene.SAMPLE, Scene.DISCOVERY -> if (live) 0f else rotation
                else -> 0f
            }
            camera()?.let { move(it.move(from, to, delta, turn).position, manual = true) }
        }, end = {
            touching = false
            if (!moved && page.lift(down)) publish() else evaluate()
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
        if (closed) return
        val old = settings
        if (value == old && layout != null) return
        settings = value
        if (old?.enabled != value.enabled || old.consent != value.consent ||
            old.simulateTimeout != value.simulateTimeout || old.scene != value.scene || old.navigating != value.navigating) {
            accessVersion++
            down = null
        }
        if (old?.followLeg != value.followLeg || old?.navigating != value.navigating) followUpdates.take()
        deck.simulateTimeout = value.simulateTimeout
        if (!value.enabled || value.consent != true || value.scene == Scene.PICK_EMPTY ||
            (old?.navigating == true && !value.navigating && deck.streetPaused)) stopStreet()
        if (old?.padding != value.padding || layout == null) sizeChanged() else evaluate()
    }

    private fun stopStreet() {
        if (foreground) window?.discard()
        trial?.authorize(null)
        work?.cancel()
        if (page.active?.view?.engine == Engine.MAINLAND) releasePage() else page.interrupt()
        publish()
    }

    fun awaitLayout() {
        if (layout == null || closed) return
        layout = null
        deferFrame()
    }

    private fun deferFrame() {
        work?.cancel()
        trial?.authorize(null)
        deck.removeCallbacks(tick)
        deck.suspendInput()
        down = null
        touching = false
        page.interrupt()
        publish()
    }

    private fun sizeChanged() {
        val padding = settings?.padding ?: return
        val w = deck.width
        val h = deck.height
        if (layout?.let { it.width == w && it.height == h && it.padding == padding } == true) return
        if (w <= padding.left + padding.right || h <= padding.top + padding.bottom) {
            awaitLayout()
            return
        }
        val previous = deck.streetCamera?.layout ?: layout
        if (live && previous?.let { it.width != w || it.height != h } == true) stopStreet()
        layout = MapLayout(w, h, padding, density, ++layoutVersion)
        evaluate()
    }

    fun visible(value: Boolean) {
        visible = value
        if (value) resume() else pause()
    }

    fun resumeIfVisible() {
        if (visible) resume()
    }

    fun resume() {
        if (foreground || closed || window?.claim(this) == false) return
        pausedWatch?.cancel()
        pausedWatch = null
        foreground = true
        accessVersion++
        if (deck.streetPaused && (pausedRevision != container.offlineLibrary.revision.value ||
            pausedTrip?.let { it != NavigationRuntime.state.value.idInHand } == true ||
            container.baiduStreetConsent.agreed.value != true || container.isOffline())) stopStreet()
        if (trial != null) {
            observeNetwork()
            scope.launch { trial.coverage() } // warm the validated index off the UI thread
        }
        // Do not issue a speculative camera with the previous offline answer. The
        // revision collector supplies an initial value on every resume.
        hasMaps = null
        scope.launch {
            container.offlineLibrary.revision.collect { version ->
                if (offlineRevision != null && version != offlineRevision) {
                    hasMaps = null
                    // The current global style was built with the previous offline library.
                    releasePage()
                    stopStreet()
                    accessVersion++
                }
                val offline = withContext(Dispatchers.IO) { container.offlineLibrary.hasMaps() }
                if (foreground && version == container.offlineLibrary.revision.value) {
                    offlineRevision = version
                    hasMaps = offline
                    if (offline) stopStreet()
                    evaluate()
                }
            }
        }.also { offlineWatch = it }
    }

    private var offlineWatch: Job? = null
    private var pausedWatch: Job? = null

    /** Compose may stop collecting while the Activity is hidden. A revocation, changed
     * offline library, stopped trip or memory pressure must still release the SDK view. */
    private fun watchPausedStreet(trip: String?, version: Int) {
        val memory = MemoryShortage { if (deck.streetPaused) stopStreet() }
        pausedWatch = scope.launch {
            deck.context.registerComponentCallbacks(memory)
            try {
                combine(container.baiduStreetConsent.agreed, container.offlineLibrary.revision,
                    NavigationRuntime.state.map { it.idInHand }.distinctUntilChanged()) { allowed, offline, current ->
                    allowed != true || offline != version || trip != null && current != trip
                }.first { invalid -> invalid }
                if (deck.streetPaused) stopStreet()
            } finally {
                deck.context.unregisterComponentCallbacks(memory)
            }
        }
    }

    private fun observeNetwork() {
        val service = connectivity ?: return
        var current = service.activeNetwork
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = update()
            override fun onLost(network: Network) = update()
            private fun update() {
                if (!foreground || watcher !== this || current == service.activeNetwork) return
                current = service.activeNetwork
                accessVersion++
                if (current == null) stopStreet()
                evaluate()
            }
        }
        runCatching {
            service.registerDefaultNetworkCallback(listener, Handler(Looper.getMainLooper()))
            watcher = listener
        }
    }

    private fun releasePage() {
        // Revocation and a layout with no usable content can cancel an animator without
        // pausing the Activity. Do not leave its busy or source lock on the next view.
        flight = false
        globalFlight = false
        pausedWatch?.cancel()
        pausedWatch = null
        page.background()
    }

    fun pause(keepStreet: Boolean = true) {
        if (!foreground) {
            if (!keepStreet && deck.streetPaused) stopStreet()
            return
        }
        foreground = false
        val navigating = settings?.navigating == true
        val trip = NavigationRuntime.state.value.idInHand.takeIf { navigating }
        val version = offlineRevision ?: pausedRevision.takeIf { deck.streetPaused }
        val paused = if (keepStreet && live && (!navigating || trip != null) &&
            !page.holdingPrevious && (hasMaps == false || deck.streetPaused) &&
            container.baiduStreetConsent.agreed.value == true &&
            version == container.offlineLibrary.revision.value && !container.isOffline()) {
            try {
                deck.pauseStreet()
            } catch (_: RuntimeException) {
                null
            }
        } else null
        deck.removeCallbacks(followTick)
        followUpdates.take()
        trial?.authorize(null)
        watcher?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        watcher = null
        hasMaps = null
        offlineRevision = null
        pendingZoomOut = false
        work?.cancel()
        offlineWatch?.cancel()
        deck.removeCallbacks(tick)
        deck.suspendInput()
        touching = false
        down = null
        pausedRevision = if (paused == null) null else version
        pausedTrip = if (paused == null) null else trip
        if (paused != null && version != null) {
            flight = false
            globalFlight = false
            page.background(paused)
            watchPausedStreet(trip, version)
        } else releasePage()
        publish()
    }

    fun trim() {
        if (deck.streetPaused || !foreground) stopStreet()
    }

    fun withdraw() {
        if (deck.nativeStreet || page.candidate?.view?.engine == Engine.MAINLAND) {
            stopStreet()
            evaluate()
        }
    }

    /** A new destination may resume before the outgoing composition is disposed. */
    fun yieldMap() {
        pause()
        val version = pausedRevision
        if (window != null && version != null && deck.streetPaused &&
            version == container.offlineLibrary.revision.value && container.baiduStreetConsent.agreed.value == true &&
            !container.isOffline() && settings?.navigating != true) {
            deck.detachStreet(version)?.let { window.park(this, it) }
        }
        releasePage()
        window?.leave(this)
    }

    fun close() {
        if (closed) return
        closed = true
        yieldMap()
        pausedWatch?.cancel()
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

    private fun move(next: DiscoveryCameraPosition, manual: Boolean = false) {
        if (closed) return
        position = next
        revision++
        // A pinch may send several moves before the worker finishes checking the last one.
        // Compare against the last checked camera, even when the final touch delta is zero.
        pendingZoomOut = manual && settings?.navigating == true && page.active?.view?.engine == Engine.MAINLAND &&
            deck.visibleCamera?.let { next.zoom < it.position.zoom } == true
        if (!pendingZoomOut) onPosition(next)
        evaluate()
    }

    /** Decide whether an existing street texture can carry the whole locate animation.
     * The callback never grants SDK access and may be cancelled by a newer UI command. */
    fun checkLocate(destination: DiscoveryCameraPosition, result: (Boolean) -> Unit): Job = scope.launch {
        val from = camera()
        val source = page.active?.view
        val visible = deck.visibleCamera
        val local = if (foreground && from != null && visible != null && source?.engine == Engine.MAINLAND &&
            !page.holdingPrevious && settings?.scene == Scene.DISCOVERY) {
            // A fresh fix can supersede a cached one while its last frame is still in flight.
            val index = simulation ?: approvedCoverage()
            index.coversLocate(from, from.copy(position = destination), ::margins) &&
                (from == visible || index.check(from, visible, ::margins).keep == Coverage.INSIDE)
        } else false
        result(local && foreground && source === page.active?.view && from == camera())
    }

    /** Every external camera, including each flight leg, goes through the same preflight as gestures. */
    fun place(target: DiscoveryCameraPosition, globalOnly: Boolean = false, animating: Boolean = false) {
        if (closed) return
        followUpdates.take()
        // Some card and restore effects repeat a target already proven in this layout.
        // Complete the caller's idle callback without asking the SDK to reload it.
        if (!animating && !globalOnly && !flight && !globalFlight && !touching &&
            target == position && !page.switching && onVerifiedStreet && deck.streetCamera == camera()) {
            onPosition(position)
            publish()
            return
        }
        flight = animating
        globalFlight = globalOnly
        if (touching && settings?.followLeg != null) return
        down = null
        move(target.flatPosition())
    }

    fun follow(target: DiscoveryCameraPosition) {
        val seen = camera()
        if (seen == null || !live || settings?.followLeg == null || !foreground) return place(target)
        if (touching) return
        val waiting = page.switching || page.waitingForFrame || !page.selectable && work?.isActive == true
        followUpdates.offer(seen, target, waiting)?.let { place(it) }
    }

    fun refresh() = evaluate()

    override fun globalCamera(frame: Frame, position: DiscoveryCameraPosition) {
        if (!foreground || touching || flight || frame.view.engine != Engine.GLOBAL || !page.accepts(frame)) return
        move(position.flatPosition())
    }

    fun theme(dark: Boolean) {
        if (art.dark == dark) return
        art.dark = dark
        if (page.active?.view?.engine == Engine.MAINLAND || page.candidate != null) stopStreet()
        deck.changeStyle()
        evaluate()
    }

    fun search(target: DiscoveryCameraPosition) {
        deck.gestures?.cancel()
        touching = false
        down = null
        // evaluate() invalidates the old camera grant synchronously, before checking the jump.
        move(target)
    }

    fun zoom(delta: Float) {
        val camera = camera() ?: return
        val centre = camera.layout.content.center
        deck.gestures?.cancel()
        touching = false
        move(camera.move(centre, centre, delta).position, manual = true)
    }

    fun disable() {
        settings?.let { configure(it.copy(enabled = false)) }
    }

    fun retry() {
        page.retry()
        publish()
    }

    private fun margins(camera: BusinessCamera) = if (live) MainlandCoverage.margins(camera)
        else Margins(128f * density, 64f * density)

    private fun evaluate() {
        val requested = camera() ?: return
        val config = settings ?: return
        if (!foreground || closed || hasMaps == null) return
        if (!config.layersReady) {
            deferFrame()
            return
        }
        work?.cancel()
        trial?.authorize(null)
        deck.removeCallbacks(tick)
        val intent = page.interrupt()
        // Pending business targets might never have been issued on the visible surface.
        val retained = window?.parked
        val sweptFrom = deck.streetCamera ?: retained?.camera
            ?: deck.visibleCamera.takeIf { page.active?.view?.engine == Engine.MAINLAND }
        val busy = touching || flight || config.cardMoving
        pendingQuestion = false
        val requireGlobal = globalFlight
        work = scope.launch {
            val index = simulation ?: if (flight && requireGlobal) null else trial?.coverage()
            val camera = if (pendingZoomOut && config.navigating && !requireGlobal && sweptFrom != null && index != null) {
                index.limitZoomOut(sweptFrom, requested, ::margins)
            } else requested
            val coverage = index?.check(camera, sweptFrom, ::margins)
                ?: CoverageResult(camera.version, Coverage.UNKNOWN, Coverage.UNKNOWN)
            // A paused texture has no live grant to fall back on. A resize or a
            // displacement without a current proof requires a fresh entry check.
            if (deck.streetPaused && (sweptFrom == null || coverage.permittedPrevious != sweptFrom.version)) {
                releasePage()
                evaluate()
                return@launch
            }
            if (pendingZoomOut) {
                pendingZoomOut = false
                position = camera.position
                onPosition(position)
            }
            val snapshot = camera.snapshot(config.anchor, camera.position.center.takeIf { config.followLeg != null },
                config.scene, navigating = config.navigating)
            val access = access(config, snapshot)
            val request = ViewRequest(snapshot, coverage, access, interaction = Interaction(
                touching = touching, animating = flight, cardMoving = config.cardMoving, forceGlobal = requireGlobal,
            ))
            if (retained != null && window.parked === retained) {
                val inherited = retained.dark == art.dark && offlineRevision == retained.offlineRevision &&
                    page.inheritStreet(request, intent, retained.camera) { frame ->
                        if (!window.take(this@SampleController, retained)) return@inheritStreet false
                        deck.inheritStreet(frame, retained)
                        true
                    }
                if (!inherited) window.discard()
            }
            if (trial != null && request.decide(page.active?.view?.engine).target == Engine.MAINLAND) {
                trial.authorize(camera, offlineRevision)
            }
            page.submit(request, intent)
            // Ask only when consent is the sole missing condition for a fresh entry. This
            // hypothetical decision never grants the SDK a camera or changes stored consent.
            pendingQuestion = !busy && config.consent == null &&
                request.decide(null, access.copy(consent = true)).target == Engine.MAINLAND
            publish()
            if (busy) return@launch
            // Handler delays use uptime, the coordinator measures elapsed time. An early wake
            // must schedule the remainder even when no other view is live to signal a frame.
            do {
                delay(page.idleRemainingMs)
            } while (page.idleRemainingMs > 0L)
            page.tick()
            publish()
            if (pendingQuestion && !touching) {
                pendingQuestion = false
                prompt()
            }
        }
    }

    private fun access(config: SampleSettings, snapshot: CameraSnapshot): Access {
        // "Online" and "keyBound" are fake prerequisites for the in-memory simulator only.
        val base = if (trial == null) Access(
            scenes = setOf(config.scene), globalAllowed = true, online = true, channelAllowed = true,
            sdkAvailable = true, keyBound = true, requestsBounded = true, concurrentViewsAllowed = true,
        ) else {
            val current = trial.access
            val online = current.online && !container.isOffline() &&
                deck.context.checkSelfPermission(android.Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
            current.copy(
                keyBound = BuildConfig.BAIDU_API_KEY_CONFIGURED && current.keyBound,
                sdkAvailable = current.sdkAvailable && snapshot.streetPoseSupported && watcher != null,
                online = online,
                globalAllowed = hasMaps != null && current.globalAllowed && trial.globalRights.permits(
                    hasToken = trial.globalToken != null, hasMaps = hasMaps == true, online = online,
                ),
            )
        }
        val consent = if (trial == null) config.consent else config.consent == true && base.consent == true
        return base.copy(enabled = config.enabled && (trial == null || base.enabled), consent = consent,
            revision = accessVersion, hasMaps = hasMaps != false || base.hasMaps)
    }

    private var timeoutRetry: Job? = null
    private var timeout: Job? = null
    private var waiting: Frame? = null
    private fun publish() {
        val pending = page.candidate ?: page.active?.takeIf { page.waitingForFrame }
        if (waiting != pending) {
            waiting = pending
            timeout?.cancel()
            timeout = if (pending == null) null else scope.launch {
                do {
                    delay(page.remainingMs.coerceAtLeast(1L))
                } while (waiting == pending && page.remainingMs > 0L)
                if (waiting == pending) {
                    page.tick()
                    publish()
                }
            }
        }
        val retryDelay = page.retryDelayMs
        if (!foreground || retryDelay == null) {
            timeoutRetry?.cancel()
            timeoutRetry = null
        } else if (timeoutRetry == null) {
            timeoutRetry = scope.launch {
                do {
                    delay((page.retryDelayMs ?: break).coerceAtLeast(1L))
                } while ((page.retryDelayMs ?: 0L) > 0L)
                timeoutRetry = null
                if (foreground && !touching && !flight && page.takeStreetRetry()) evaluate()
            }
        }
        val value = status
        if (value.ready && foreground) {
            deck.restoreInput()
            (art.page as? RoutePageOverlay)?.refreshNative()
        }
        deck.coverMessage(value, layout)
        deck.invalidate()
        if (!closed) onStatus(value)
        if (followUpdates.waiting && page.selectable && !page.switching) {
            deck.removeCallbacks(followTick)
            deck.postOnAnimation(followTick)
        }
    }

    override fun streetLaidOut(frame: Frame) = page.streetLaidOut(frame)
    override fun awaitingRender(frame: Frame) = page.awaitingRender(frame)

    override fun globalPose(frame: Frame, alignment: Alignment?) {
        if (page.observeGlobal(frame, alignment)) {
            deck.removeCallbacks(tick)
            deck.postOnAnimation(tick)
        }
    }

    override fun rendered(frame: Frame, proof: RenderProof) {
        if (!foreground || closed || frame != page.active && frame != page.candidate) return
        deck.prepare(frame) { acceptFrame(frame, proof) }
    }

    private fun acceptFrame(frame: Frame, proof: RenderProof) {
        if (!foreground || closed || frame != page.active && frame != page.candidate) return
        if (frame == page.candidate || frame == page.active) lastAlignment = proof.alignment
        page.rendered(frame, proof)
        if (page.candidate == null && !page.waitingForFrame) {
            timeout?.cancel()
            waiting = null
        }
        deck.removeCallbacks(tick)
        deck.postOnAnimation(tick)
    }

    override fun sources(frame: Frame) {
        if (page.accepts(frame) || frame == page.candidate && frame.view.engine == Engine.GLOBAL &&
            page.active == null) showSources()
    }

    override fun failed(frame: Frame, cause: Reason) {
        if (frame != page.active && frame != page.candidate) return
        page.fail(frame, cause)
        publish()
    }
}

private fun DiscoveryCameraPosition.flatPosition() = copy(
    center = center.copy(latitude = center.latitude.coerceIn(-85.0, 85.0)),
    zoom = zoom.takeIf(Float::isFinite)?.coerceIn(PAGE_MIN_ZOOM, PAGE_MAX_ZOOM) ?: PAGE_MIN_ZOOM,
    bearing = bearing.takeIf(Float::isFinite)?.mod(360f) ?: 0f,
    tilt = 0f,
)
