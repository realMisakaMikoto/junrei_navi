package cn.anitabi.navigator.navigation.location

import cn.anitabi.navigator.core.navigation.FusedFix
import cn.anitabi.navigator.core.navigation.FusionState
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationFusion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The one stream of positions the map and both navigation services share. Every engine runs while
 * anything holds the tracker, and their samples are fused into [fixes]. The engines stop a moment
 * after the last holder lets go, so handing over from one screen to the next never restarts them.
 * Main thread only.
 *
 * @param engines the sources that always run, in the order they are started
 * @param optional a source that only runs while [setOptionalEnabled] allows it
 * @param onHeard told of every sample as its source sent it, before they are fused
 * @param conditions what the engines were started under; a change restarts them on the next [acquire]
 */
class LiveLocationTracker(
    private val engines: List<LocationEngine>,
    private val optional: LocationEngine?,
    private val scope: CoroutineScope,
    private val elapsedMillis: () -> Long,
    private val conditions: () -> Any = {},
    private val lingerMillis: Long = LINGER_MILLIS,
    private val onHeard: (LiveFix) -> Unit = {},
) {
    private val mutableFixes = MutableStateFlow<FusedFix?>(null)
    private val mutableRunning = MutableStateFlow(false)

    /** The fused position; null until the first sample and again once nothing holds the tracker. */
    val fixes: StateFlow<FusedFix?> = mutableFixes.asStateFlow()

    /** True while something holds the tracker, whether or not any engine could be started. */
    val running: StateFlow<Boolean> = mutableRunning.asStateFlow()

    private var holders: Set<Any> = emptySet()
    private var state: FusionState? = null
    private var lingering: Job? = null
    /** True from the moment the engines are being started until they have been stopped. */
    private var active = false
    private var listening = false
    private var startedUnder: Any? = null
    private var optionalEnabled = false
    private var optionalListening = false

    /**
     * Whether [fix] still says where the phone is. The newest position stays in [fixes] after the
     * sources go quiet, as underground, and whoever starts collecting then is handed it first.
     */
    fun isFresh(fix: FusedFix): Boolean = elapsedMillis() - fix.elapsedRealtimeMillis <= LocationFusion.MAX_SAMPLE_AGE_MILLIS

    /** Holds the tracker for [holder]; false when no source can be listened to right now. */
    fun acquire(holder: Any): Boolean {
        lingering?.cancel()
        lingering = null
        holders = holders + holder
        if (!active) {
            startEngines()
        } else if (!listening || startedUnder != conditions()) {
            stopEngines()
            startEngines()
        }
        return listening
    }

    /** Lets go for [holder]. The engines stop once nobody took the tracker again within a moment. */
    fun release(holder: Any) {
        if (holder !in holders) return
        holders = holders - holder
        if (holders.isNotEmpty()) return
        lingering?.cancel()
        lingering = scope.launch {
            delay(lingerMillis)
            lingering = null
            shutDown()
        }
    }

    /** Starts or stops the optional source; it only ever runs while the tracker is held. */
    fun setOptionalEnabled(enabled: Boolean) {
        if (optionalEnabled == enabled) return
        optionalEnabled = enabled
        if (!active) return
        if (enabled) startOptional() else stopOptional()
    }

    private fun startEngines() {
        startedUnder = conditions()
        active = true
        listening = engines.map { engine -> engine.start(::onSample) }.any { it }
        if (optionalEnabled) startOptional()
        // Last: whoever watches this may switch the optional source at once, and must find it settled.
        mutableRunning.value = true
    }

    private fun startOptional() {
        optionalListening = optional?.start(::onSample) == true
        listening = listening || optionalListening
    }

    private fun stopOptional() {
        optional?.stop()
        optionalListening = false
    }

    private fun stopEngines() {
        engines.forEach(LocationEngine::stop)
        stopOptional()
        listening = false
    }

    private fun shutDown() {
        if (holders.isNotEmpty()) return
        stopEngines()
        state = null
        active = false
        mutableRunning.value = false
        mutableFixes.value = null
    }

    private fun onSample(sample: LiveFix) {
        if (!active) return
        onHeard(sample)
        val next = LocationFusion.fuse(state, sample, elapsedMillis())
        if (next === state) return
        state = next
        mutableFixes.value = next?.fix
    }

    companion object {
        /** Long enough for one screen to take over from another, short enough to cost no battery. */
        const val LINGER_MILLIS = 3_000L
    }
}
