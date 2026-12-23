package cn.anitabi.navigator.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val NANOS_PER_MILLI = 1_000_000L

/** How often a phone draws while something moves. */
private const val FRAME_MILLIS = 16L

/** Effects draw nothing, so there is nothing to keep of what they draw. */
private object NoTree : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

/**
 * Runs the effects of [content] as the app does, without a screen. [body] gets a `frame` that lets
 * the composition see what has changed since the last one, and the effects catch up with it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun effectsTest(content: @Composable () -> Unit, body: TestScope.(frame: () -> Unit) -> Unit) = runTest {
    val clock = BroadcastFrameClock()
    val recomposer = Recomposer(coroutineContext + clock)
    val running = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
    val composition = Composition(NoTree, recomposer)
    composition.setContent(content)
    val frame = {
        Snapshot.sendApplyNotifications()
        runCurrent()
        clock.sendFrame(testScheduler.currentTime * NANOS_PER_MILLI)
        runCurrent()
    }
    frame()
    body(frame)
    composition.dispose()
    recomposer.cancel()
    running.join()
}

/** Draws one [frame] after another for [millis]. Time that passes in a test in any other way passes without a frame. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.drawFor(millis: Long, frame: () -> Unit) = repeat((millis / FRAME_MILLIS).toInt()) {
    advanceTimeBy(FRAME_MILLIS)
    frame()
}
