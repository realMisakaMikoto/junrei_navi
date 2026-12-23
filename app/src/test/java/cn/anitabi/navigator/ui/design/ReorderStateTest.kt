package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReorderStateTest {
    /**
     * Rows of the given heights in a window, as a lazy list shows them. The order on screen
     * changes only in [layOut], as the list's does with the next frame.
     */
    private inner class Rows(private val heights: Map<String, Int>, override val height: Float, val allowed: IntRange) : RowWindow {
        var order = heights.keys.toList()
        var scrolled = 0f
        var passes = 0
        var shown = 0
        private var laidOut = order
        private val placements = heights.keys.associateWith { RowPlacement { shown++ } }
        val state = ReorderState(this, edgeZone = 20f, fastestScroll = 600f, onPass = { passes++ })
        private val length = heights.values.sum()

        init {
            placements.forEach { (key, placement) -> state.add(key, placement) }
            layOut()
        }

        fun layOut() {
            laidOut = order
            state.update(laidOut.withIndex().associate { (place, key) -> key to place }, allowed) { from, to ->
                order = order.toMutableList().apply { add(to, removeAt(from)) }
            }
            tops().forEach { (key, top) -> placements.getValue(key).placed(top, heights.getValue(key)) }
        }

        private fun tops(): Map<String, Float> {
            var top = -scrolled
            return laidOut.associateWith { key -> top.also { top += heights.getValue(key) } }
        }

        override fun slots(places: Map<Any, Int>): List<RowSlot> = tops()
            .filter { (key, top) -> top < height && top + heights.getValue(key) > 0f }
            .map { (key, top) -> RowSlot(places.getValue(key), top, heights.getValue(key)) }

        override fun canScroll(forward: Boolean): Boolean = if (forward) scrolled < length - height else scrolled > 0f

        override fun scrollBy(pixels: Float) {
            scrolled = (scrolled + pixels).coerceIn(0f, length - height)
        }

        fun drawnTop(key: String): Float = placements.getValue(key).top + state.offsetOf(key)
    }

    private fun rows(count: Int, height: Int = 100, window: Float = 1_000f, allowed: IntRange = 0 until count) =
        Rows((0 until count).associate { "${'a' + it}" to height }, window, allowed)

    @Test
    fun aRowFollowsTheFingerAndPassesOneRowAfterAnother() {
        val rows = rows(6)
        assertTrue(rows.state.lift("b"))
        repeat(64) {
            rows.state.drag("b", 5f)
            rows.layOut()
            assertEquals(100f + (it + 1) * 5f, rows.drawnTop("b"), 0.01f)
        }
        assertEquals(listOf("a", "c", "d", "e", "b", "f"), rows.order)
        assertEquals(3, rows.passes)
    }

    /** Several touch events can arrive before the list has laid out the first move. */
    @Test
    fun movesThatAreNotLaidOutYetAreNotToldTwice() {
        val rows = rows(6)
        rows.state.lift("b")
        repeat(64) { rows.state.drag("b", 5f) }
        assertEquals(listOf("a", "c", "d", "e", "b", "f"), rows.order)
        repeat(20) { rows.state.drag("b", -5f) }
        assertEquals(listOf("a", "c", "d", "b", "e", "f"), rows.order)
        rows.layOut()
        rows.state.drag("b", 0f)
        assertEquals(listOf("a", "c", "d", "b", "e", "f"), rows.order)
    }

    @Test
    fun aHandThatRestsOnTheLineBetweenTwoPlacesMovesNothing() {
        val rows = Rows(mapOf("a" to 60, "b" to 152, "c" to 90), 1_000f, 0..2)
        rows.state.lift("a")
        rows.state.drag("a", 76.5f)
        rows.layOut()
        assertEquals(listOf("b", "a", "c"), rows.order)
        val passes = rows.passes
        repeat(30) {
            rows.state.drag("a", if (it % 2 == 0) 0.4f else -0.4f)
            rows.layOut()
        }
        assertEquals(passes, rows.passes)
    }

    @Test
    fun aFixedStartAndEndKeepTheirPlaces() {
        val rows = rows(5, allowed = 1..3)
        rows.state.lift("c")
        rows.state.drag("c", -900f)
        rows.layOut()
        assertEquals(listOf("a", "c", "b", "d", "e"), rows.order)
        rows.state.drag("c", 1_900f)
        rows.layOut()
        assertEquals(listOf("a", "b", "d", "c", "e"), rows.order)
    }

    @Test
    fun aRowStaysInTheWindowWhenTheFingerLeavesIt() {
        val rows = rows(6, window = 350f)
        rows.state.lift("b")
        rows.state.drag("b", 5_000f)
        assertEquals(250f, rows.drawnTop("b"), 0.01f)
        // It is under the finger again as soon as the finger is back.
        rows.state.drag("b", -5_000f)
        assertEquals(100f, rows.drawnTop("b"), 0.01f)
    }

    @Test
    fun theListRunsOnUnderARowAtItsEdgeUntilTheRowIsTheLast() {
        val rows = rows(12, window = 400f)
        rows.state.lift("b")
        rows.state.drag("b", 250f)
        rows.layOut()
        val order = List(200) {
            rows.state.scrollFor(0.016f)
            rows.layOut()
            rows.order
        }
        assertEquals("b", order.last().last())
        assertEquals("One place after another", (3..11).toList(), order.map { it.indexOf("b") }.distinct())
        assertEquals(800f, rows.scrolled, 0.01f)
    }

    /** What follows the rows, as the source of the route does, does not scroll the last place away. */
    @Test
    fun theListStopsWhenTheRowHasReachedItsLastPlace() {
        val rows = rows(12, window = 400f, allowed = 0..5)
        rows.state.lift("b")
        rows.state.drag("b", 5_000f)
        rows.layOut()
        repeat(300) {
            rows.state.scrollFor(0.016f)
            rows.layOut()
        }
        assertEquals(5, rows.order.indexOf("b"))
        assertTrue("scrolled by ${rows.scrolled}", rows.scrolled in 195f..215f)
    }

    @Test
    fun aRowLiftedAtTheEdgeDoesNotRunAway() {
        val rows = rows(12, window = 400f)
        rows.state.lift("d")
        repeat(50) { rows.state.scrollFor(0.016f) }
        assertEquals(0f, rows.scrolled, 0f)
        assertEquals(3, rows.order.indexOf("d"))
    }

    @Test
    fun aRowSettlesWhereItWasLetGo() = runTest {
        val rows = rows(6)
        play(rows) {
            rows.state.lift("b")
            rows.state.drag("b", 170f)
            rows.state.drop("b")
            assertFalse(rows.state.isHeld("b"))
            assertTrue(rows.state.isAloft("b"))
            // The move is laid out after the finger has gone; the row does not jump.
            rows.layOut()
            assertEquals(270f, rows.drawnTop("b"), 0.01f)
            frames(120)
            assertFalse(rows.state.isAloft("b"))
            assertEquals(300f, rows.drawnTop("b"), 0f)
            assertEquals(1, rows.shown)
        }
        assertEquals(listOf("a", "c", "d", "b", "e", "f"), rows.order)
    }

    @Test
    fun aRowCaughtOnItsWayHomeIsTakenFromWhereItIs() = runTest {
        val rows = rows(6)
        play(rows) {
            rows.state.lift("b")
            rows.state.drag("b", 40f)
            rows.state.drop("b")
            frames(4)
            val top = rows.drawnTop("b")
            assertTrue("$top", top > 100f && top < 140f)
            assertTrue(rows.state.lift("b"))
            assertEquals(top, rows.drawnTop("b"), 0.01f)
            frames(60)
            assertTrue(rows.state.isHeld("b"))
        }
    }

    @Test
    fun aSecondFingerNeitherTakesNorMovesARow() {
        val rows = rows(6)
        assertTrue(rows.state.lift("b"))
        assertFalse(rows.state.lift("d"))
        rows.state.drag("d", 300f)
        rows.state.nudge("d", 1)
        rows.state.drop("d")
        assertTrue(rows.state.isHeld("b"))
        assertEquals(rows.order.sorted(), rows.order)
    }

    @Test
    fun theButtonsMoveARowByOnePlaceWithinItsLimits() = runTest {
        val rows = rows(5, allowed = 1..3)
        play(rows) {
            rows.state.nudge("b", -1)
            rows.state.nudge("a", 1)
            rows.state.nudge("d", 1)
            assertEquals(listOf("a", "b", "c", "d", "e"), rows.order)
            rows.state.nudge("b", 1)
            rows.layOut()
            assertEquals(listOf("a", "c", "b", "d", "e"), rows.order)
            assertEquals("It glides from where it was", 100f, rows.drawnTop("b"), 0.01f)
            frames(120)
            assertEquals(200f, rows.drawnTop("b"), 0f)
            assertEquals("It is brought into view", 1, rows.shown)
        }
    }

    @Test
    fun onlyTheSameRowsInAnotherOrderCountAsReordered() {
        val state = ReorderState(rows(1), 20f, 600f)
        fun update(vararg keys: String) =
            state.update(keys.withIndex().associate { (place, key) -> key to place }, keys.indices) { _, _ -> }
        assertFalse(update("a", "b", "c"))
        assertFalse(update("a", "b", "c"))
        assertTrue(update("b", "a", "c"))
        assertFalse(update("b", "a"))
    }

    private var now = 0L

    /** Plays [scenario] while the state runs on a clock of its own. */
    private suspend fun TestScope.play(rows: Rows, scenario: suspend Frames.() -> Unit) {
        val clock = BroadcastFrameClock()
        val job = launch(clock) { rows.state.run() }
        runCurrent()
        Frames(this, clock).scenario()
        job.cancel()
    }

    private inner class Frames(private val scope: TestScope, private val clock: BroadcastFrameClock) {
        fun frames(count: Int) = repeat(count) {
            Snapshot.sendApplyNotifications()
            scope.runCurrent()
            now += 16_666_667L
            clock.sendFrame(now)
            scope.runCurrent()
        }
    }
}
