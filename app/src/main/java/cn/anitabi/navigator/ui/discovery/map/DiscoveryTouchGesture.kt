package cn.anitabi.navigator.ui.discovery.map

import kotlin.math.hypot

/** The touch phases the AMap adapter forwards; other `MotionEvent` actions are ignored. */
internal enum class DiscoveryTouchAction { DOWN, MOVE, POINTER_DOWN, UP, CANCEL }

/** Camera changes this soon after the finger lifts (double-tap zoom, fling) are the user's. */
internal const val DISCOVERY_GESTURE_SETTLE_MILLIS = 350L

/**
 * Tells a real map gesture from a tap. A finger that never leaves the touch slop is a tap, even
 * though real fingers always jitter a few pixels; a second finger or travel beyond the slop is
 * a gesture, reported at most once per touch.
 */
internal data class DiscoveryTouchGestureState(
    val touching: Boolean = false,
    val downX: Float = 0f,
    val downY: Float = 0f,
    val gestureReported: Boolean = false,
    val releasedAtMillis: Long? = null,
    /** Where the last finger lifted, for SDK callbacks that report a tap without a position. */
    val lastRelease: ScreenPoint? = null,
)

internal data class DiscoveryTouchStep(val state: DiscoveryTouchGestureState, val gestureStarted: Boolean)

internal fun DiscoveryTouchGestureState.onTouch(
    action: DiscoveryTouchAction,
    x: Float,
    y: Float,
    timeMillis: Long,
    touchSlopPx: Float,
): DiscoveryTouchStep = when (action) {
    DiscoveryTouchAction.DOWN -> DiscoveryTouchStep(
        DiscoveryTouchGestureState(touching = true, downX = x, downY = y, lastRelease = lastRelease),
        gestureStarted = false,
    )
    DiscoveryTouchAction.MOVE -> startGestureIf(touching && hypot(x - downX, y - downY) > touchSlopPx)
    DiscoveryTouchAction.POINTER_DOWN -> startGestureIf(touching)
    DiscoveryTouchAction.UP -> DiscoveryTouchStep(
        copy(touching = false, releasedAtMillis = timeMillis, lastRelease = ScreenPoint(x, y)),
        gestureStarted = false,
    )
    DiscoveryTouchAction.CANCEL -> DiscoveryTouchStep(copy(touching = false, releasedAtMillis = timeMillis), false)
}

/** A camera change the app did not start, while touching or just after, is a gesture too. */
internal fun DiscoveryTouchGestureState.onCameraChange(timeMillis: Long, programmatic: Boolean): DiscoveryTouchStep {
    val released = releasedAtMillis
    val nearTouch = touching || (released != null && timeMillis - released in 0..DISCOVERY_GESTURE_SETTLE_MILLIS)
    return startGestureIf(!programmatic && nearTouch)
}

private fun DiscoveryTouchGestureState.startGestureIf(condition: Boolean): DiscoveryTouchStep =
    if (condition && !gestureReported) DiscoveryTouchStep(copy(gestureReported = true), gestureStarted = true)
    else DiscoveryTouchStep(this, gestureStarted = false)
