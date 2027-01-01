package cn.anitabi.navigator.ui.discovery.map

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Real-time platform touch injection in screen coordinates. Unlike Compose's batched `click()`,
 * each event reaches the native map view at its own time, as a finger's events do. A drag has to be
 * made here: Compose's fingers press with no weight at all, and the map does not take that for a drag.
 */
internal object NativeTouch {
    /** A straight drag from [start] to [end] in [steps] moves, [stepMillis] apart. */
    fun swipe(start: Offset, end: Offset, steps: Int, stepMillis: Long, afterEach: () -> Unit = {}) {
        send(start, straight(start, end, steps, stepMillis), end, steps * stepMillis, afterEach)
    }

    /** The same drag by a finger that rests at [end] before it leaves, so that nothing is flung. */
    fun drag(start: Offset, end: Offset, steps: Int = 12, stepMillis: Long = 25L, afterEach: () -> Unit = {}) {
        val still = steps * stepMillis + REST_MILLIS
        send(start, straight(start, end, steps, stepMillis) + (end to still), end, still, afterEach)
    }

    /** A real fingertip tap: it wobbles a couple of pixels inside the touch slop before lifting. */
    fun jitteredTap(at: Offset, afterEach: () -> Unit = {}) {
        val moves = listOf(at + Offset(2f, 2f) to 30L, at + Offset(-1f, 1f) to 60L)
        send(at, moves, at + Offset(-1f, 1f), 90L, afterEach)
    }

    private fun straight(start: Offset, end: Offset, steps: Int, stepMillis: Long): List<Pair<Offset, Long>> =
        (1..steps).map { step -> start + (end - start) * (step.toFloat() / steps) to step * stepMillis }

    private fun send(
        down: Offset,
        moves: List<Pair<Offset, Long>>,
        up: Offset,
        upAfterMillis: Long,
        afterEach: () -> Unit,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        var lastPoint = down
        fun event(action: Int, point: Offset, eventTime: Long) {
            SystemClock.sleep((eventTime - SystemClock.uptimeMillis()).coerceAtLeast(0))
            lastPoint = point
            val motion = MotionEvent.obtain(downTime, eventTime, action, point.x, point.y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try { instrumentation.sendPointerSync(motion) } finally { motion.recycle() }
            afterEach()
        }
        try {
            event(MotionEvent.ACTION_DOWN, down, downTime)
            moves.forEach { (point, offset) -> event(MotionEvent.ACTION_MOVE, point, downTime + offset) }
            event(MotionEvent.ACTION_UP, up, downTime + upAfterMillis)
        } catch (failure: Throwable) {
            runCatching { event(MotionEvent.ACTION_CANCEL, lastPoint, SystemClock.uptimeMillis()) }
                .onFailure(failure::addSuppressed)
            throw failure
        }
    }

    private const val REST_MILLIS = 300L
}
