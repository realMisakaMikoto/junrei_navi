package cn.anitabi.navigator.navigation.location

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationFusion
import cn.anitabi.navigator.core.navigation.LocationOrigin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake engines on virtual time; no position here was read from a device. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveLocationTrackerTest {
    private class FakeEngine(var canStart: Boolean = true) : LocationEngine {
        var starts = 0
        var running = false
        private var sink: ((LiveFix) -> Unit)? = null

        override fun start(onSample: (LiveFix) -> Unit): Boolean {
            starts++
            running = canStart
            sink = onSample.takeIf { canStart }
            return canStart
        }

        override fun stop() {
            running = false
            sink = null
        }

        fun send(sample: LiveFix) = sink?.invoke(sample)
    }

    private val here = GeoPoint(35.0, 135.0)
    private fun sample(at: Long) = LiveFix(here, 5.0, at, LocationOrigin.PLATFORM_GPS)

    private fun TestScope.tracker(
        engines: List<FakeEngine>,
        optional: FakeEngine? = null,
        conditions: () -> Any = {},
    ) = LiveLocationTracker(engines, optional, backgroundScope, { testScheduler.currentTime }, conditions)

    @Test fun enginesRunOnlyWhileSomethingHoldsTheTracker() = runTest {
        val engine = FakeEngine()
        val tracker = tracker(listOf(engine))
        assertFalse(engine.running)
        assertTrue(tracker.acquire("map"))
        assertTrue(engine.running)
        assertTrue(tracker.running.value)
        tracker.release("map")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS + 1)
        assertFalse(engine.running)
        assertFalse(tracker.running.value)
    }

    @Test fun aPositionKeptFromBeforeTheSourcesWentQuietIsNotFresh() = runTest {
        val engine = FakeEngine()
        val tracker = tracker(listOf(engine))
        tracker.acquire("navigation")
        engine.send(sample(at = 0))
        val fix = requireNotNull(tracker.fixes.value)
        assertTrue(tracker.isFresh(fix))
        advanceTimeBy(LocationFusion.MAX_SAMPLE_AGE_MILLIS + 1)
        assertEquals(fix, tracker.fixes.value)
        assertFalse(tracker.isFresh(fix))
    }

    @Test fun aWatcherSwitchingTheOptionalSourceOnAsTheTrackerStartsStartsItOnce() = runTest {
        val optional = FakeEngine()
        val tracker = tracker(listOf(FakeEngine()), optional)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            tracker.running.collect { running -> tracker.setOptionalEnabled(running) }
        }
        tracker.acquire("map")
        assertTrue(optional.running)
        assertEquals(1, optional.starts)
    }

    @Test fun aSecondHolderKeepsTheEnginesRunningWithoutARestart() = runTest {
        val engine = FakeEngine()
        val tracker = tracker(listOf(engine))
        tracker.acquire("map")
        tracker.acquire("navigation")
        tracker.release("map")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS * 2)
        assertTrue(engine.running)
        assertEquals(1, engine.starts)
    }

    @Test fun takingOverWithinTheLingerNeverStopsTheEngines() = runTest {
        val engine = FakeEngine()
        val tracker = tracker(listOf(engine))
        tracker.acquire("locate")
        tracker.release("locate")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS - 1)
        tracker.acquire("tracking")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS * 2)
        assertTrue(engine.running)
        assertEquals(1, engine.starts)
    }

    @Test fun samplesBecomeTheFusedPositionAndAreForgottenAfterShutdown() = runTest {
        val engine = FakeEngine()
        val tracker = tracker(listOf(engine))
        tracker.acquire("map")
        assertNull(tracker.fixes.value)
        engine.send(sample(0))
        assertEquals(here, tracker.fixes.value?.coordinate)
        tracker.release("map")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS + 1)
        assertNull(tracker.fixes.value)
    }

    @Test fun acquireSaysNoWhenNoEngineCanListen() = runTest {
        val engine = FakeEngine(canStart = false)
        val tracker = tracker(listOf(engine))
        assertFalse(tracker.acquire("map"))
        engine.canStart = true
        assertTrue(tracker.acquire("navigation"))
        assertEquals(2, engine.starts)
    }

    @Test fun changedConditionsRestartTheEnginesOnTheNextAcquire() = runTest {
        val engine = FakeEngine()
        var precise = false
        val tracker = tracker(listOf(engine)) { precise }
        tracker.acquire("map")
        precise = true
        tracker.acquire("navigation")
        assertEquals(2, engine.starts)
        tracker.acquire("locate")
        assertEquals(2, engine.starts)
    }

    /** As guidance does when the user allows the exact position on the way. */
    @Test fun aHolderMayAskAgainAndStillLetsGoAtOnce() = runTest {
        val engine = FakeEngine()
        var precise = false
        val tracker = tracker(listOf(engine)) { precise }
        tracker.acquire("navigation")
        precise = true
        assertTrue(tracker.acquire("navigation"))
        assertEquals(2, engine.starts)
        tracker.release("navigation")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS + 1)
        assertFalse(engine.running)
    }

    @Test fun optionalEngineRunsOnlyWhileEnabledAndHeld() = runTest {
        val always = FakeEngine()
        val optional = FakeEngine()
        val tracker = tracker(listOf(always), optional)
        tracker.setOptionalEnabled(true)
        assertFalse(optional.running)
        tracker.acquire("map")
        assertTrue(optional.running)
        tracker.setOptionalEnabled(false)
        assertFalse(optional.running)
        tracker.setOptionalEnabled(true)
        tracker.release("map")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS + 1)
        runCurrent()
        assertFalse(optional.running)
        assertNotNull(tracker)
    }

    @Test fun optionalEngineAloneIsEnoughToListen() = runTest {
        val always = FakeEngine(canStart = false)
        val optional = FakeEngine()
        val tracker = tracker(listOf(always), optional)
        tracker.setOptionalEnabled(true)
        assertTrue(tracker.acquire("map"))
    }
}
