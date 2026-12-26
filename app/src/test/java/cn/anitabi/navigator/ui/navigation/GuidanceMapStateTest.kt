package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.effectsTest
import cn.anitabi.navigator.ui.map.GuidanceView
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Test

/** Whoever looks around on the map does not have to bring it back themselves. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuidanceMapStateTest {
    private var hasUser by mutableStateOf(true)

    private fun onTheMap(initial: GuidanceView = GuidanceView.FOLLOW, body: TestScope.(GuidanceMapState, (Long) -> Unit) -> Unit) {
        val map = GuidanceMapState(initial)
        effectsTest(content = { ReturnToUser(map, hasUser) }) { frame ->
            body(map) { millis ->
                frame()
                advanceTimeBy(millis)
                frame()
            }
        }
    }

    private fun GuidanceMapState.drag() {
        touched(true)
        movedByUser()
    }

    @Test
    fun `a map that was dragged comes back eight seconds after the finger has left it`() = onTheMap { map, wait ->
        map.drag()
        wait(60_000L)
        assertEquals("held for a minute", GuidanceView.FREE, map.view)
        map.touched(false)
        wait(RETURN_AFTER_MILLIS - 100L)
        assertEquals(GuidanceView.FREE, map.view)
        wait(200L)
        assertEquals(GuidanceView.FOLLOW, map.view)
    }

    @Test
    fun `every touch starts the time again, however short it is`() = onTheMap { map, wait ->
        map.drag()
        map.touched(false)
        wait(5_000L)
        map.touched(true)
        map.touched(false)
        wait(5_000L)
        assertEquals(GuidanceView.FREE, map.view)
        wait(3_100L)
        assertEquals(GuidanceView.FOLLOW, map.view)
    }

    @Test
    fun `the button brings it back at once, and the next drag counts anew`() = onTheMap { map, wait ->
        map.drag()
        map.touched(false)
        wait(7_000L)
        map.showUser()
        assertEquals(GuidanceView.FOLLOW, map.view)
        map.drag()
        map.touched(false)
        wait(7_000L)
        assertEquals(GuidanceView.FREE, map.view)
    }

    @Test
    fun `whoever asked for the whole way keeps it, also after moving it`() = onTheMap { map, wait ->
        map.drag()
        map.showOverview()
        map.touched(false)
        wait(60_000L)
        assertEquals(GuidanceView.OVERVIEW, map.view)
        map.drag()
        map.touched(false)
        wait(60_000L)
        assertEquals(GuidanceView.FREE, map.view)
    }

    @Test
    fun `at a place, or without a position, nothing pulls the map away`() {
        onTheMap(initial = GuidanceView.OVERVIEW) { map, wait ->
            map.drag()
            map.touched(false)
            wait(60_000L)
            assertEquals(GuidanceView.FREE, map.view)
            map.showUser()
            map.drag()
            map.touched(false)
            wait(60_000L)
            assertEquals("also after they looked for themselves", GuidanceView.FREE, map.view)
        }
        hasUser = false
        onTheMap { map, wait ->
            map.drag()
            map.touched(false)
            wait(60_000L)
            assertEquals(GuidanceView.FREE, map.view)
            hasUser = true
            wait(RETURN_AFTER_MILLIS + 100L)
            assertEquals(GuidanceView.FOLLOW, map.view)
        }
    }
}
