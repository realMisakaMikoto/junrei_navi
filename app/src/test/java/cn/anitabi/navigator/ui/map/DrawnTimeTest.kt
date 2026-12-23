package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.drawFor
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long a map waits for the card, which moves only while the screen draws. */
@OptIn(ExperimentalCoroutinesApi::class)
class DrawnTimeTest {
    private var isOver by mutableStateOf(false)

    private fun waitTest(body: TestScope.(frame: () -> Unit) -> Unit) = effectsTest(
        content = {
            LaunchedEffect(Unit) {
                waitForDrawnTime(1_000)
                isOver = true
            }
        },
        body = body,
    )

    @Test
    fun itIsOverOnceTheScreenHasDrawnForAsLong() = waitTest { frame ->
        drawFor(900, frame)
        assertFalse(isOver)
        drawFor(200, frame)
        assertTrue(isOver)
    }

    @Test
    fun timeWithoutAFrameDoesNotCount() = waitTest { frame ->
        advanceTimeBy(60_000)
        runCurrent()
        frame()
        assertFalse(isOver)
    }

    @Test
    fun aFewLongFramesAreNotEnoughForACardToGetWhereItIsGoing() = waitTest { frame ->
        repeat(10) {
            advanceTimeBy(400)
            frame()
        }
        assertFalse(isOver)
        repeat(20) {
            advanceTimeBy(400)
            frame()
        }
        assertTrue("A slow phone gets to see its map all the same", isOver)
    }
}
