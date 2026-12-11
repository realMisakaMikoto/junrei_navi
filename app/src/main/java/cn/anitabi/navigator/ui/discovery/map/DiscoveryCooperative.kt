package cn.anitabi.navigator.ui.discovery.map

import android.os.SystemClock
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlin.coroutines.coroutineContext

/** Main-thread work is cut into stretches this long, then the frame gets its turn. */
private const val MAIN_SEGMENT_MILLIS = 4

/** Bound each stretch of SDK work; no work is dropped to meet the frame budget. */
internal suspend inline fun <T> List<T>.forEachCooperatively(trace: DiscoveryLoadTrace, action: (T) -> Unit) {
    var started = SystemClock.uptimeMillis()
    var segment = if (trace.enabled) System.nanoTime() else null
    var workNanos = 0L
    var segments = 0L
    try { for (item in this) {
        coroutineContext.ensureActive()
        action(item)
        if (SystemClock.uptimeMillis() - started >= MAIN_SEGMENT_MILLIS) {
            segment?.let { workNanos += System.nanoTime() - it; segments++; segment = null }
            yield()
            started = SystemClock.uptimeMillis()
            if (trace.enabled) segment = System.nanoTime()
        }
    } } finally {
        segment?.let { workNanos += System.nanoTime() - it; segments++ }
        trace.increment(DiscoveryLoadCounter.MAIN_THREAD_SEGMENT_COUNT, segments)
        trace.increment(DiscoveryLoadCounter.MAIN_THREAD_WORK_NANOS, workNanos)
    }
}
