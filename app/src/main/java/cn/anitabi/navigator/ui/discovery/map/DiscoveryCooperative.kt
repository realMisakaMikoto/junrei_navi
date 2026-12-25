package cn.anitabi.navigator.ui.discovery.map

import android.os.SystemClock
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Main-thread work is cut into stretches this long, then the frame gets its turn. */
private const val MAIN_SEGMENT_MILLIS = 4
/**
 * The pause between two stretches. It has to be one: a coroutine of a composition that only yields
 * goes on within the same message of the main thread, and no frame or touch comes in between.
 */
private const val MAIN_PAUSE_MILLIS = 1L

/** Bound each stretch of SDK work; no work is dropped to meet the frame budget. */
internal suspend inline fun <T> List<T>.forEachCooperatively(
    trace: DiscoveryLoadTrace,
    now: () -> Long = SystemClock::uptimeMillis,
    action: (T) -> Unit,
) {
    var started = now()
    var segment = if (trace.enabled) System.nanoTime() else null
    var workNanos = 0L
    var segments = 0L
    try { for (item in this) {
        coroutineContext.ensureActive()
        action(item)
        if (now() - started >= MAIN_SEGMENT_MILLIS) {
            segment?.let { workNanos += System.nanoTime() - it; segments++; segment = null }
            delay(MAIN_PAUSE_MILLIS)
            started = now()
            if (trace.enabled) segment = System.nanoTime()
        }
    } } finally {
        segment?.let { workNanos += System.nanoTime() - it; segments++ }
        trace.increment(DiscoveryLoadCounter.MAIN_THREAD_SEGMENT_COUNT, segments)
        trace.increment(DiscoveryLoadCounter.MAIN_THREAD_WORK_NANOS, workNanos)
    }
}
