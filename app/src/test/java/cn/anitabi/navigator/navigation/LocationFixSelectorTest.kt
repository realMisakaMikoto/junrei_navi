package cn.anitabi.navigator.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationFixSelectorTest {
    @Test
    fun `the first fix goes on whatever it is`() {
        assertTrue(LocationFixSelector().accepts(LocationSourceKind.NETWORK, accuracyMeters = 800.0, nowMillis = 0L))
    }

    @Test
    fun `a coarser network fix does not interrupt satellites that still report`() {
        val selector = LocationFixSelector()
        val forwarded = (0L..10_000L step 1_000L).filter { now ->
            if (now % 2_000L == 0L) {
                selector.accepts(LocationSourceKind.GPS, accuracyMeters = 5.0, nowMillis = now)
            } else {
                selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = now)
            }
        }

        assertEquals("only the satellite fixes, every two seconds", (0L..10_000L step 2_000L).toList(), forwarded)
    }

    @Test
    fun `the same source goes on when it gets worse`() {
        val selector = LocationFixSelector()
        selector.accepts(LocationSourceKind.GPS, accuracyMeters = 5.0, nowMillis = 0L)

        assertTrue(selector.accepts(LocationSourceKind.GPS, accuracyMeters = 20.0, nowMillis = 2_000L))
        assertFalse(
            "and the network is now measured against the worse fix",
            selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 3_000L),
        )
    }

    @Test
    fun `the network takes over once satellites were silent for six seconds, and satellites take it back at once`() {
        val selector = LocationFixSelector()
        selector.accepts(LocationSourceKind.GPS, accuracyMeters = 5.0, nowMillis = 0L)

        assertFalse(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 2_000L))
        assertFalse(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 4_000L))
        assertFalse("six seconds is not yet more than six", selector.accepts(LocationSourceKind.NETWORK, 30.0, 6_000L))
        assertTrue(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 6_001L))
        assertTrue(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 8_000L))
        assertTrue(selector.accepts(LocationSourceKind.GPS, accuracyMeters = 5.0, nowMillis = 8_500L))
        assertFalse(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 10_000L))
    }

    @Test
    fun `a fix that was held back does not restart the six seconds`() {
        val selector = LocationFixSelector()
        selector.accepts(LocationSourceKind.GPS, accuracyMeters = 5.0, nowMillis = 0L)
        selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 5_000L)

        assertTrue(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 30.0, nowMillis = 6_001L))
    }

    @Test
    fun `a fix as exact as the last one goes on from any source`() {
        val selector = LocationFixSelector()
        selector.accepts(LocationSourceKind.GPS, accuracyMeters = 20.0, nowMillis = 0L)

        assertTrue(selector.accepts(LocationSourceKind.FUSED, accuracyMeters = 20.0, nowMillis = 1_000L))
        assertTrue(selector.accepts(LocationSourceKind.NETWORK, accuracyMeters = 12.0, nowMillis = 1_500L))
        assertFalse(selector.accepts(LocationSourceKind.GPS, accuracyMeters = 20.0, nowMillis = 2_000L))
    }

    @Test
    fun `a fix of unknown accuracy waits for the silence, and anything is as exact as it`() {
        val selector = LocationFixSelector()
        selector.accepts(LocationSourceKind.GPS, accuracyMeters = 5.0, nowMillis = 0L)

        assertFalse(selector.accepts(LocationSourceKind.NETWORK, Double.POSITIVE_INFINITY, nowMillis = 2_000L))
        assertTrue(selector.accepts(LocationSourceKind.NETWORK, Double.POSITIVE_INFINITY, nowMillis = 6_001L))
        assertTrue(selector.accepts(LocationSourceKind.GPS, accuracyMeters = 400.0, nowMillis = 6_500L))
    }
}
