package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryCooperativeTest {
    /** Runs all that is waiting within one message, like the dispatcher of a composition on the main thread. */
    private class InOneMessage(private val mainThread: CoroutineDispatcher) : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting += block
            if (waiting.size == 1) mainThread.dispatch(context, ::runAll)
        }

        private fun runAll() {
            while (waiting.isNotEmpty()) {
                waiting.first().run()
                waiting.removeFirst()
            }
        }
    }

    /** What happens in which order when a touch comes during the first of three steps that take so long. */
    private fun orderWithStepsOf(millis: Long): List<String> {
        val done = mutableListOf<String>()
        runTest {
            val mainThread = StandardTestDispatcher(testScheduler)
            var clock = 0L
            launch(InOneMessage(mainThread)) {
                listOf("first", "second", "third").forEachCooperatively(DiscoveryLoadTrace(), now = { clock }) { step ->
                    if (step == "first") launch(mainThread) { done += "touch" }
                    clock += millis
                    done += step
                }
            }
        }
        return done
    }

    @Test fun aLongLoopLetsATouchInBetweenItsSteps() =
        assertEquals(listOf("first", "touch", "second", "third"), orderWithStepsOf(millis = 5))

    @Test fun aShortLoopIsDoneInOneGo() =
        assertEquals(listOf("first", "second", "third", "touch"), orderWithStepsOf(millis = 1))
}
