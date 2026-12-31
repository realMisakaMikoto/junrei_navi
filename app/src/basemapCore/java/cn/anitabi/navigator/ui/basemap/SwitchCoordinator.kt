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
    val scene: Scene = Scene.SAMPLE,
    val interaction: Interaction = Interaction(),
    val theme: Long = 0,
)

/**
 * One instance per visible page. Lease identity distinguishes two pages even when their counters match.
 * The caller cancels any pending work before projecting a new command on a worker, then submits its result.
 */
internal class SwitchCoordinator(private val host: MapHost, private val now: () -> Long) {
    private var serial = 0L
    private var intent = 0L
    private var lastAccess: Access? = null
    private var request: ViewRequest? = null
    private var decision: Decision? = null
    private var stableSince = 0L
    private var started = 0L
    private var handoff: CameraSnapshot? = null
    private var ready: Alignment? = null
    private var measured: Alignment? = null
    private var appliedAt = 0L
    private var confirmed: Frame? = null
    private var closed = false
    private val retryAfter = mutableMapOf<Engine, Long>()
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
    val selectable get() = !holdingPrevious && active != null && confirmed == active && request?.interaction?.busy == false
    val waitingForFrame get() = !holdingPrevious && active != null && confirmed != active && request?.interaction?.busy == false
    val idleRemainingMs get() = (IDLE_MS - (now() - stableSince)).coerceAtLeast(0L)
    val remainingMs get() = (TIMEOUT_MS - (now() - if (candidate == null) appliedAt else started)).coerceAtLeast(0L)
    fun accepts(frame: Frame) = selectable && frame == active

    /** Synchronous touch-down / command / resize boundary, before asynchronous coverage work. */
    fun interrupt(): Long {
        if (closed) return intent
        discardCandidate()
        request = null
        decision = null
        confirmed = null
        stableSince = now()
        return ++intent
    }

    fun submit(next: ViewRequest, expectedIntent: Long = intent) {
        if (closed || expectedIntent != intent || next.coverage.version != next.snapshot.camera.version || next == request) return
        val previous = request
        discardCandidate()
        stableSince = now()
        val sameAccess = lastAccess == next.access
        if (!sameAccess) retryAfter.clear()
        lastAccess = next.access
        request = next
        if (active?.theme?.let { it != next.theme } == true) dropActive()
        val current = active?.view?.engine
        val choice = BasemapPolicy.decide(next.scene, next.access, next.coverage.forEngine(current), current,
            next.snapshot.camera.position.zoom.toDouble(), next.interaction)
        decision = choice
        reason = choice.reason
        // Do not send an unsafe zoom, even briefly. Retain only a previously proven frame that
        // the worker rechecked with current margins. Revocation, flights and resize still stop it.
        val shown = active
        holdingPrevious = choice.stopCurrent && choice.reason == Reason.AREA && choice.target == Engine.GLOBAL &&
            current == Engine.MAINLAND && next.access.concurrentViewsAllowed && sameAccess &&
            !next.interaction.forceGlobal && next.coverage.keep == Coverage.MIXED && measured != null &&
            shown != null && shown.version == next.coverage.permittedPrevious &&
            shown.version.layout == next.snapshot.camera.version.layout
        if (choice.stopCurrent && !holdingPrevious) dropActive()
        // A disallowed target is never sent to the old map, even for the first frame of a flight.
        val old = active
        if (!holdingPrevious && old != null && (old.version != next.snapshot.camera.version || old.access != next.access.revision ||
                previous?.snapshot != next.snapshot || confirmed != old)) {
            val frame = frame(old.view, next)
            confirmed = null
            measured = null
            active = frame
            appliedAt = now()
            safely(frame) { host.apply(frame, next.snapshot) }
        }
        tick()
    }

    /** Called at rest, on a deadline or on the next display frame after proof, never as proof itself. */
    fun tick() {
        val next = request ?: return
        val loading = candidate
        if (loading != null) {
            if (now() - started >= TIMEOUT_MS) {
                fail(loading, Reason.TIMEOUT)
            } else if (ready != null && !next.interaction.busy) {
                val old = active
                safely(loading) {
                    host.commit(loading.view, old?.view)
                    holdingPrevious = false
                    active = loading
                    confirmed = loading
                    measured = ready
                    candidate = null
                    handoff = null
                    ready = null
                    lastElapsedMs = now() - started
                    if (old != null) host.release(old.view)
                    reason = decision!!.reason
                }
            }
            return
        }
        if (waitingForFrame) {
            if (now() - appliedAt >= TIMEOUT_MS) fail(requireNotNull(active), Reason.TIMEOUT)
            return
        }
        var target = decision?.target ?: return
        if (target == active?.view?.engine) return
        if (now() < (retryAfter[target] ?: 0L)) {
            if (active != null || target == Engine.GLOBAL || !next.access.globalAllowed) return
            target = Engine.GLOBAL
            if (now() < (retryAfter[target] ?: 0L)) return
        }
        if (next.interaction.busy) return
        if ((active != null || target == Engine.MAINLAND) && idleRemainingMs > 0L) return
        val snapshot = measured?.takeUnless { holdingPrevious }?.let(next.snapshot::observedBy) ?: next.snapshot
        if (!next.access.concurrentViewsAllowed) dropActive()
        val frame = frame(MapLease(target, ++serial), next)
        handoff = snapshot
        candidate = frame
        started = now()
        reason = Reason.LOADING
        safely(frame) { host.mount(frame, snapshot) }
    }

    fun rendered(frame: Frame, proof: RenderProof) {
        if (closed || request == null || (frame != candidate && frame != active)) return
        if (frame == active && holdingPrevious) return
        if (!proof.laidOut || !proof.loaded || !proof.overlays || !proof.renderedAfterCommand || !proof.cameraMatches) return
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
            confirmed = frame
        }
    }

    fun fail(frame: Frame, cause: Reason = Reason.FAILED) {
        if (closed || request == null || frame != candidate && frame != active) return
        retryAfter[frame.view.engine] = now() + COOLDOWN_MS
        reason = cause
        if (frame == candidate) {
            lastElapsedMs = now() - started
            discardCandidate()
        } else dropActive()
        if (active == null && candidate == null) tick()
    }

    fun retry() {
        retryAfter.clear()
        tick()
    }

    fun background() {
        if (closed) return
        interrupt()
        dropActive()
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
        holdingPrevious = false
        active = null
        confirmed = null
        measured = null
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
        const val COOLDOWN_MS = 30_000L
    }
}
