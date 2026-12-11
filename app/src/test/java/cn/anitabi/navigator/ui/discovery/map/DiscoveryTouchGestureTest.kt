package cn.anitabi.navigator.ui.discovery.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryTouchGestureTest {
    private val slop = 16f

    @Test fun jitteredTapIsNotAGesture() {
        val (state, started) = run(
            Triple(DiscoveryTouchAction.DOWN, 100f to 100f, 0L),
            Triple(DiscoveryTouchAction.MOVE, 102f to 101f, 30L),
            Triple(DiscoveryTouchAction.MOVE, 99f to 102f, 60L),
            Triple(DiscoveryTouchAction.UP, 99f to 102f, 90L),
        )
        assertEquals(0, started)
        assertEquals(ScreenPoint(99f, 102f), state.lastRelease)
    }

    @Test fun travelBeyondTheSlopIsOneGesture() {
        val (_, started) = run(
            Triple(DiscoveryTouchAction.DOWN, 100f to 100f, 0L),
            Triple(DiscoveryTouchAction.MOVE, 110f to 110f, 20L),
            Triple(DiscoveryTouchAction.MOVE, 140f to 100f, 40L),
            Triple(DiscoveryTouchAction.MOVE, 200f to 100f, 60L),
        )
        assertEquals(1, started)
    }

    @Test fun aSecondFingerIsAGestureWithoutTravel() {
        val (_, started) = run(
            Triple(DiscoveryTouchAction.DOWN, 100f to 100f, 0L),
            Triple(DiscoveryTouchAction.POINTER_DOWN, 100f to 100f, 10L),
        )
        assertEquals(1, started)
    }

    @Test fun everyTouchMayReportItsOwnGesture() {
        val (_, started) = run(
            Triple(DiscoveryTouchAction.DOWN, 0f to 0f, 0L),
            Triple(DiscoveryTouchAction.MOVE, 50f to 0f, 10L),
            Triple(DiscoveryTouchAction.UP, 50f to 0f, 20L),
            Triple(DiscoveryTouchAction.DOWN, 0f to 0f, 1_000L),
            Triple(DiscoveryTouchAction.MOVE, 0f to 50f, 1_010L),
        )
        assertEquals(2, started)
    }

    @Test fun userCameraChangesDuringOrJustAfterATouchAreGestures() {
        val touching = run(Triple(DiscoveryTouchAction.DOWN, 0f to 0f, 0L)).first
        assertTrue(touching.onCameraChange(5L, programmatic = false).gestureStarted)

        val released = run(
            Triple(DiscoveryTouchAction.DOWN, 0f to 0f, 0L),
            Triple(DiscoveryTouchAction.UP, 0f to 0f, 100L),
        ).first
        assertTrue(released.onCameraChange(100L + DISCOVERY_GESTURE_SETTLE_MILLIS, programmatic = false).gestureStarted)
        assertFalse(released.onCameraChange(101L + DISCOVERY_GESTURE_SETTLE_MILLIS, programmatic = false).gestureStarted)
    }

    @Test fun theAppsOwnCameraMoveAfterATapIsNotAGesture() {
        val released = run(
            Triple(DiscoveryTouchAction.DOWN, 0f to 0f, 0L),
            Triple(DiscoveryTouchAction.UP, 0f to 0f, 80L),
        ).first
        assertFalse(released.onCameraChange(120L, programmatic = true).gestureStarted)
    }

    @Test fun cameraChangesWithoutAnyTouchAreNotGestures() {
        assertFalse(DiscoveryTouchGestureState().onCameraChange(10L, programmatic = false).gestureStarted)
    }

    private fun run(vararg events: Triple<DiscoveryTouchAction, Pair<Float, Float>, Long>): Pair<DiscoveryTouchGestureState, Int> =
        events.fold(DiscoveryTouchGestureState() to 0) { (state, started), (action, position, time) ->
            val step = state.onTouch(action, position.first, position.second, time, slop)
            step.state to started + if (step.gestureStarted) 1 else 0
        }
}
