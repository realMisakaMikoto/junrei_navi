package cn.anitabi.navigator.ui.basemap

/** The host lives on the UI thread. Only mount and apply may issue SDK camera commands. */
internal interface MapHost {
    fun mount(frame: Frame, camera: CameraSnapshot)
    fun apply(frame: Frame, camera: CameraSnapshot, correction: Alignment? = null)
    /** Transfer visibility, input, accessibility and attribution in one UI transaction. */
    fun commit(view: MapLease, previous: MapLease?)
    fun release(view: MapLease)
}

internal class MapLease(val engine: Engine, val generation: Long)
internal data class Frame(
    val view: MapLease,
    val version: ViewVersion,
    val access: Long,
    val theme: Long,
    val command: Long,
    val correction: Int = 0,
)

internal data class RenderProof(
    val laidOut: Boolean,
    val loaded: Boolean,
    val overlays: Boolean,
    val renderedAfterCommand: Boolean,
    val cameraMatches: Boolean,
    val alignment: Alignment?,
)

internal data class ViewRequest(
    val snapshot: CameraSnapshot,
    val coverage: CoverageResult,
    val access: Access,
    val interaction: Interaction = Interaction(),
    val theme: Long = 0,
) {
    fun decide(current: Engine?, rights: Access = access): Decision {
        // A jump between mainland areas can cross water. Never move the old surface
        // along that path. A new one needs the stricter destination entry check.
        val restart = current == Engine.MAINLAND && coverage.keep != Coverage.INSIDE
        val area = if (restart) coverage.entry else coverage.forEngine(current)
        val decision = BasemapPolicy.decide(snapshot.scene, rights, area, current,
            snapshot.camera.position.zoom.toDouble(), interaction)
        return if (restart) decision.copy(stopCurrent = true) else decision
    }
}

/**
 * One instance per visible page. Lease identity distinguishes two pages even when their counters match.
 * The caller cancels any pending work before projecting a new command on a worker, then submits its result.
 */
internal class SwitchCoordinator(
    private val host: MapHost,
    private val firstGlobalMs: Long = TIMEOUT_MS,
    private val now: () -> Long,
) {
    private var serial = 0L
    private var intent = 0L
    private var lastAccess: Access? = null
    private var request: ViewRequest? = null
    private var decision: Decision? = null
    private var stableSince = 0L
    private var started = 0L
    private var hasPresented = false
    private var mountTimeout = TIMEOUT_MS
    private var handoff: CameraSnapshot? = null
    private var ready: Alignment? = null
    private var measured: Alignment? = null
    private var sourcePose: Alignment? = null
    private var measuredSnapshot: CameraSnapshot? = null
    private var appliedAt = 0L
    private var activeTimeout = TIMEOUT_MS
    private var confirmed: Frame? = null
    private var pressed: Frame? = null
    // The first global texture may still be loading when the card finishes measuring. Keep the
    // texture only, with no frame, input or callbacks, until we recheck access and the next target.
    private var unplacedGlobal: Frame? = null
    private var closed = false
    private data class Backoff(val until: Long, val cause: Reason)
    private val retryAfter = mutableMapOf<Engine, Backoff>()
    private var retriedStreet = false

    // One fresh coverage check after an SDK timeout or invalid map data. Recovery must not
    // require a nudge. No automatic loop on repeated timeouts, bad keys or alignment errors.
    val retryDelayMs: Long? get() {
        val cooldown = retryAfter[Engine.MAINLAND] ?: return null
        if (cooldown.cause != Reason.TIMEOUT && cooldown.cause != Reason.TILES) return null
        if (retriedStreet || decision?.target != Engine.MAINLAND ||
            active?.view?.engine != Engine.GLOBAL || candidate != null || !selectable) return null
        return (cooldown.until - now()).coerceAtLeast(0L)
    }

    fun takeStreetRetry(): Boolean {
        if (retryDelayMs != 0L) return false
        retriedStreet = true
        return true
    }
    private fun cooling(engine: Engine?) = retryAfter[engine]?.takeIf { now() < it.until }
    var active: Frame? = null
        private set
    var candidate: Frame? = null
        private set
    var reason = Reason.DISABLED
        private set
    var lastElapsedMs: Long? = null
        private set
    var holdingPrevious = false
        private set
    val selectable get() = pressed == null && !holdingPrevious && active != null && confirmed == active &&
        request?.interaction?.busy == false
    val waitingForFrame get() = !holdingPrevious && active != null && confirmed != active && request?.interaction?.busy == false
    val switching get() = candidate != null || decision?.target?.let {
        (holdingPrevious || it != active?.view?.engine) && cooling(it) == null
    } == true
    val idleRemainingMs get() = (IDLE_MS - (now() - stableSince)).coerceAtLeast(0L)
    val remainingMs get() = if (candidate == null) (activeTimeout - (now() - appliedAt)).coerceAtLeast(0L)
        else (mountTimeout - (now() - started)).coerceAtLeast(0L)
    fun accepts(frame: Frame) = selectable && frame == active

    /** A stationary tap on the sole, settled view needs no camera or fresh tile request. Any
     * real movement, permission change, layout or independent command invalidates this shortcut. */
    fun press(frame: Frame?): Boolean {
        if (frame == null || !accepts(frame) || switching || candidate != null) return false
        pressed = frame
        ++intent
        return true
    }

    fun lift(frame: Frame?): Boolean {
        val start = pressed ?: return false
        pressed = null
        return frame == start && accepts(start)
    }

    /** Synchronous touch-down / command / resize boundary, before asynchronous coverage work. */
    fun interrupt(): Long {
        if (closed) return intent
        pressed = null
        if (active == null && candidate?.view?.engine == Engine.GLOBAL) {
            unplacedGlobal = candidate
            candidate = null
        }
        discardCandidate()
        request = null
        decision = null
        confirmed = null
        sourcePose = null
        stableSince = now()
        return ++intent
    }

    fun submit(next: ViewRequest, expectedIntent: Long = intent) {
        if (closed || expectedIntent != intent || next.coverage.version != next.snapshot.camera.version || next == request) return
        val previous = request
        sourcePose = null
        pressed = null
        discardCandidate()
        stableSince = now()
        val sameAccess = lastAccess == next.access
        if (!sameAccess) {
            retryAfter.clear()
            retriedStreet = false
        }
        lastAccess = next.access
        request = next
        if (active?.theme?.let { it != next.theme } == true) dropActive()
        val current = active?.view?.engine
        val choice = next.decide(current)
        decision = choice
        reason = cooling(choice.target)?.cause ?: choice.reason
        val opening = unplacedGlobal
        unplacedGlobal = null
        if (opening != null) {
            if (sameAccess && opening.theme == next.theme && choice.target == Engine.GLOBAL &&
                cooling(Engine.GLOBAL) == null) {
                val fresh = frame(opening.view, next)
                handoff = next.snapshot
                candidate = fresh
                started = now()
                reason = Reason.LOADING
                safely(fresh) { host.apply(fresh, next.snapshot) }
                return
            }
            host.release(opening.view)
        }
        // Keep only a separately authorized, stationary view. Never send it the outbound
        // camera. The old frame stays visible but no stale selection can be made on it.
        val shown = active
        val visualChange = choice.target == Engine.GLOBAL && (choice.reason == Reason.AREA || choice.reason == Reason.COMMAND) ||
            choice.target == Engine.MAINLAND && choice.reason == Reason.STREET
        holdingPrevious = choice.stopCurrent && visualChange && current == Engine.MAINLAND &&
            next.access.concurrentViewsAllowed && sameAccess &&
            // submit already checked the new layout. The separate proof names the exact old
            // camera and layout, which may still include the open search sheet.
            shown != null && shown.version == next.coverage.permittedPrevious
        if (choice.stopCurrent && !holdingPrevious) dropActive()
        // A disallowed target is never sent to the old map, even for the first frame of a flight.
        val old = active
        // A consent change does not move the global map. Use its proven frame, rather
        // than issue a no-op camera command that may never generate a fresh idle event.
        if (old?.view?.engine == Engine.GLOBAL && choice.target == Engine.MAINLAND &&
            measured != null && measuredSnapshot == next.snapshot) {
            confirmed = old
        } else if (!holdingPrevious && old != null && (old.version != next.snapshot.camera.version || old.access != next.access.revision ||
                previous?.snapshot != next.snapshot || confirmed != old)) {
            val frame = frame(old.view, next)
            confirmed = null
            measured = null
            active = frame
            appliedAt = now()
            activeTimeout = TIMEOUT_MS
            safely(frame) { host.apply(frame, next.snapshot) }
        }
        tick()
    }

    /** Any page, including a saved route preview, may be the first to start the SDK.
     * Only the current texture's progress can extend the initial deadline. After
     * first presentation this also requires a permitted old map to stay visible. */
    private fun canWaitFor(frame: Frame) = frame == candidate && frame.correction == 0 &&
        now() - started < mountTimeout &&
        (!hasPresented || (active != null && request?.access?.concurrentViewsAllowed == true))

    fun streetLaidOut(frame: Frame) {
        if (frame.view.engine == Engine.MAINLAND && canWaitFor(frame)) {
            mountTimeout = maxOf(mountTimeout, RENDER_LIMIT_MS)
        }
    }

    /** A map with data can take several seconds to repaint after search changes the
     * padding. Do not evict an already visible street map while the new pose renders.
     * Progress cannot confirm a frame, transfer input, or reset the start time. */
    fun awaitingRender(frame: Frame) {
        if (frame.view.engine != Engine.MAINLAND) return
        if (canWaitFor(frame)) {
            mountTimeout = STREET_RENDER_LIMIT_MS
        } else if (frame == active && waitingForFrame && frame.correction == 0 &&
            now() - appliedAt < TIMEOUT_MS) {
            activeTimeout = STREET_RENDER_LIMIT_MS
        }
    }

    /** An already visible global map can report a matching camera while still fetching
     * tiles or updating its location layers. Use only its measured scale and pixel. This
     * can never confirm a frame, enable taps, or commit an incomplete destination. */
    fun observeGlobal(frame: Frame, alignment: Alignment?): Boolean {
        if (frame != active || frame.view.engine != Engine.GLOBAL || !waitingForFrame || candidate != null ||
            request?.access?.concurrentViewsAllowed != true || decision?.target != Engine.MAINLAND ||
            sourcePose != null || alignment?.acceptable != true) return false
        sourcePose = alignment
        return true
    }

    /** Called at rest, on a deadline or on the next display frame after proof, never as proof itself. */
    fun tick() {
        if (pressed != null) return
        val next = request ?: return
        val loading = candidate
        if (loading != null) {
            if (now() - started >= mountTimeout) {
                fail(loading, Reason.TIMEOUT)
            } else if (ready != null && !next.interaction.busy) {
                val old = active
                safely(loading) {
                    host.commit(loading.view, old?.view)
                    holdingPrevious = false
                    sourcePose = null
                    active = loading
                    hasPresented = true
                    if (loading.view.engine == Engine.MAINLAND) {
                        retryAfter.remove(Engine.MAINLAND)
                        retriedStreet = false
                    }
                    confirmed = loading
                    measured = ready
                    measuredSnapshot = next.snapshot
                    candidate = null
                    handoff = null
                    ready = null
                    lastElapsedMs = now() - started
                    if (old != null) host.release(old.view)
                    // A working fallback must not advertise the failed candidate as ready.
                    val requested = requireNotNull(decision)
                    reason = cooling(requested.target)?.cause ?: requested.reason
                }
            }
            return
        }
        if (waitingForFrame && (sourcePose == null || cooling(Engine.MAINLAND) != null)) {
            if (now() - appliedAt >= activeTimeout) fail(requireNotNull(active), Reason.TIMEOUT)
            return
        }
        var target = decision?.target ?: return
        if (!holdingPrevious && target == active?.view?.engine) return
        if (cooling(target) != null) {
            if (active != null || target == Engine.GLOBAL || !next.access.globalAllowed) return
            target = Engine.GLOBAL
            if (cooling(target) != null) return
        }
        if (next.interaction.busy) return
        if ((active != null || target == Engine.MAINLAND) && idleRemainingMs > 0L) return
        val snapshot = (measured ?: sourcePose)?.takeUnless { holdingPrevious }?.let(next.snapshot::observedBy) ?: next.snapshot
        if (!next.access.concurrentViewsAllowed) dropActive()
        val frame = frame(MapLease(target, ++serial), next)
        handoff = snapshot
        candidate = frame
        // The previous global texture is gone after a background stop or a street
        // handoff. Leaving a held street view needs a cold global texture too.
        mountTimeout = when {
            target != Engine.GLOBAL -> TIMEOUT_MS
            !hasPresented -> firstGlobalMs
            holdingPrevious && next.snapshot.scene == Scene.DISCOVERY -> COLD_GLOBAL_MS
            else -> TIMEOUT_MS
        }
        started = now()
        reason = Reason.LOADING
        safely(frame) { host.mount(frame, snapshot) }
    }

    fun rendered(frame: Frame, proof: RenderProof) {
        if (closed || request == null || (frame != candidate && frame != active)) return
        if (frame == active && holdingPrevious) return
        if (!proof.laidOut || !proof.loaded || !proof.overlays || !proof.renderedAfterCommand || !proof.cameraMatches) return
        if (frame == active) sourcePose = null
        val alignment = proof.alignment
        if (alignment == null) return fail(frame, Reason.ALIGNMENT)
        if (!alignment.acceptable) {
            val snapshot = if (frame == candidate) requireNotNull(handoff) else request!!.snapshot
            if (frame.correction >= 2) return fail(frame, Reason.ALIGNMENT)
            val corrected = frame.copy(command = ++serial, correction = frame.correction + 1)
            if (frame == candidate) {
                candidate = corrected
                ready = null
            } else {
                active = corrected
                confirmed = null
            }
            safely(corrected) { host.apply(corrected, snapshot, alignment) }
        } else if (frame == candidate) {
            ready = alignment
        } else {
            measured = alignment
            measuredSnapshot = request?.snapshot
            confirmed = frame
        }
    }

    fun fail(frame: Frame, cause: Reason = Reason.FAILED) {
        if (closed || request == null || frame != candidate && frame != active) return
        retryAfter[frame.view.engine] = Backoff(now() + COOLDOWN_MS, cause)
        reason = cause
        if (frame == candidate) {
            lastElapsedMs = now() - started
            // Time spent waiting on the other SDK must not expire the visible view's
            // own deadline if it was still drawing the last location layer.
            if (waitingForFrame && sourcePose != null) appliedAt = now()
            discardCandidate()
        } else dropActive()
        if (active == null && candidate == null) tick()
    }

    fun retry() {
        retryAfter.clear()
        retriedStreet = false
        tick()
    }

    /** Adopt only the physical texture. New lease identity prevents the previous page's
     * events from matching even when both pages start with identical version counters. */
    fun inheritStreet(
        next: ViewRequest,
        expectedIntent: Long,
        previous: BusinessCamera,
        attach: (Frame) -> Boolean,
    ): Boolean {
        if (closed || intent != expectedIntent || active != null || candidate != null ||
            next.coverage.version != next.snapshot.camera.version ||
            next.coverage.permittedPrevious != previous.version || next.coverage.keep != Coverage.INSIDE ||
            next.decide(Engine.MAINLAND).target != Engine.MAINLAND) return false
        val fresh = Frame(MapLease(Engine.MAINLAND, ++serial), previous.version, next.access.revision, next.theme, ++serial)
        if (!attach(fresh)) return false
        active = fresh
        hasPresented = true
        lastAccess = null
        return true
    }

    /** Any page can pause its committed TextureMapView. Keep no input, frame
     * proof or entry grant. The next submit must authorize the view and apply a new command. */
    fun background(pausedStreet: MapLease? = null) {
        if (closed) return
        val retained = pausedStreet?.engine == Engine.MAINLAND && pausedStreet === active?.view && !holdingPrevious
        interrupt()
        unplacedGlobal?.let { host.release(it.view) }
        unplacedGlobal = null
        if (retained) {
            // A paused view cannot be the fallback behind a different provider.
            lastAccess = null
            measured = null
            measuredSnapshot = null
        } else {
            dropActive()
            hasPresented = false
        }
        reason = Reason.BACKGROUND
    }

    fun close() {
        if (closed) return
        background()
        closed = true
        reason = Reason.CLOSED
    }

    private fun frame(view: MapLease, next: ViewRequest) =
        Frame(view, next.snapshot.camera.version, next.access.revision, next.theme, ++serial)

    private fun discardCandidate() {
        val discarded = candidate
        candidate = null
        handoff = null
        ready = null
        if (discarded != null) host.release(discarded.view)
    }

    private fun dropActive() {
        val discarded = active
        pressed = null
        holdingPrevious = false
        active = null
        confirmed = null
        measured = null
        measuredSnapshot = null
        sourcePose = null
        if (discarded != null) host.release(discarded.view)
    }

    private inline fun safely(frame: Frame, action: () -> Unit) {
        try {
            action()
        } catch (_: RuntimeException) {
            fail(frame)
        } catch (_: LinkageError) {
            fail(frame)
        }
    }

    companion object {
        const val IDLE_MS = 200L
        const val TIMEOUT_MS = 3_000L
        const val RENDER_LIMIT_MS = 6_000L
        const val STREET_RENDER_LIMIT_MS = 10_000L
        const val COLD_GLOBAL_MS = 10_000L
        const val COOLDOWN_MS = 30_000L
    }
}
