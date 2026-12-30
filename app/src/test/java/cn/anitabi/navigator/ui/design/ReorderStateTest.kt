package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.Density
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
        val state = ReorderState(this, edgeZone = 24f, fastestScroll = 720f, touchSlop = 8f, onPass = { passes++ })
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

        override fun scrollBy(pixels: Float): Float {
            val before = scrolled
            scrolled = (scrolled + pixels).coerceIn(0f, maxOf(0f, length - height))
            return scrolled - before
        }

        fun drawnTop(key: String): Float = placements.getValue(key).top + state.offsetOf(key)

        /** The row a finger hits at [y]. One in the air lies over the others. */
        fun at(y: Float): String = order.filter { y - drawnTop(it) in 0f..heights.getValue(it).toFloat() }
            .let { hit -> hit.firstOrNull(state::isAloft) ?: hit.first() }
    }

    private fun rows(count: Int, height: Int = 100, window: Float = 1_000f, allowed: IntRange = 0 until count) =
        Rows((0 until count).associate { "${'a' + it}" to height }, window, allowed)

    /** Stops in the half-open card as large as they are there, with one pixel for each dp. The fourth is cut by the lower edge. */
    private fun stops(count: Int, allowed: IntRange = 0 until count) = rows(count, height = 64, window = 250f, allowed = allowed)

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
        val order = listOf(rows.order) + List(200) {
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
    fun aQuickDragStopsAtTheLastPlaceEvenBeforeTheNextLayout() {
        val rows = rows(15, window = 450f, allowed = 1..7)
        rows.state.lift("b")
        repeat(15) { rows.state.drag("b", 110f) }
        rows.layOut()
        assertEquals(7, rows.order.indexOf("b"))
        assertEquals(350f, rows.scrolled, .01f)
        // The lift started 100 px below the top. Go beyond it to test the other limit too.
        repeat(17) { rows.state.drag("b", -110f) }
        rows.layOut()
        assertEquals(1, rows.order.indexOf("b"))
        assertEquals(100f, rows.scrolled, .01f)
    }

    @Test
    fun aRowLiftedAtTheEdgeDoesNotRunAway() {
        val rows = rows(12, window = 400f)
        rows.state.lift("d")
        repeat(50) { rows.state.scrollFor(0.016f) }
        assertEquals(0f, rows.scrolled, 0f)
        assertEquals(3, rows.order.indexOf("d"))
    }

    /** The lowest row in sight reaches into the edge as soon as it is lifted, and no finger keeps quite still. */
    @Test
    fun aRestingFingerAtAnEdgeMovesNothing() = runTest {
        for ((key, scrolled, tremor) in listOf(Triple("d", 0f, 3f), Triple("b", 100f, -3f))) {
            val rows = stops(12).apply { this.scrolled = scrolled }.also { it.layOut() }
            play(rows) {
                rows.state.lift(key)
                repeat(9) {
                    rows.state.drag(key, if (it % 2 == 0) tremor else -tremor)
                    watch(rows, frames = 20)
                }
            }
            assertEquals("$key has kept its place", rows.order.sorted(), rows.order)
            assertEquals(scrolled, rows.scrolled, 3f)
        }
    }

    /** Pushed on as far as a row is high, however fast, and let go as soon as a hand can. */
    @Test
    fun aRowPushedOnByOnePlaceAtAnEdgeGoesOnePlaceFurther() = runTest {
        for ((key, scrolled, way) in listOf(Triple("d", 0f, 64f), Triple("d", 200f, -64f))) for (frames in listOf(6, 20, 40)) {
            val rows = stops(12).apply { this.scrolled = scrolled }.also { it.layOut() }
            play(rows) {
                rows.state.lift(key)
                repeat(frames) {
                    rows.state.drag(key, way / frames)
                    watch(rows)
                }
                watch(rows, frames = 9)
                rows.state.drop(key)
                watch(rows, frames = 60)
            }
            assertEquals("$key pushed by $way in $frames frames", if (way > 0) 4 else 2, rows.order.indexOf(key))
        }
    }

    /** The finger goes on where the row cannot. The list goes that way in its place, and comes back with the finger. */
    @Test
    fun theListGoesTheWayTheEdgeKeepsTheRowFromGoing() {
        val rows = stops(12)
        rows.state.lift("c")
        repeat(40) {
            rows.state.drag("c", 5f)
            rows.layOut()
        }
        assertEquals("It stops at the edge", 186f, rows.drawnTop("c"), 0.01f)
        assertEquals(200f - 58f, rows.scrolled, 0.01f)
        assertEquals(5, rows.order.indexOf("c"))
        repeat(40) {
            rows.state.drag("c", -5f)
            rows.layOut()
        }
        assertEquals(0f, rows.scrolled, 0.01f)
        assertEquals(rows.order.sorted(), rows.order)
    }

    /** Whoever has pushed a stop past the last place it can take lets the finger sink back a little. That moves nothing. */
    @Test
    fun aFingerThatWentTooFarFirstComesBackToTheRow() {
        val rows = stops(6)
        rows.scrolled = 134f
        rows.layOut()
        rows.state.lift("e")
        repeat(40) {
            rows.state.drag("e", 5f)
            rows.layOut()
        }
        val order = rows.order
        assertEquals(5, order.indexOf("e"))
        val beyond = 200f - (186f - 122f)
        rows.state.drag("e", -beyond)
        rows.layOut()
        assertEquals(order, rows.order)
        assertEquals("The end of the list", 134f, rows.scrolled, 0f)
        rows.state.drag("e", -40f)
        assertEquals("It is under the finger again", 146f, rows.drawnTop("e"), 0.01f)
    }

    @Test
    fun theListRunsSlowlyAtFirstUnderARowThatIsHeldAtItsEdge() = runTest {
        val rows = stops(40)
        play(rows) {
            rows.state.lift("b")
            rows.state.drag("b", 122f)
            watch(rows, frames = 30)
            assertTrue("${rows.scrolled} after half a second", rows.scrolled in 1f..32f)
            watch(rows, frames = 90)
            val after2Seconds = rows.scrolled
            watch(rows, frames = 60)
            assertEquals("At full speed", 720f, rows.scrolled - after2Seconds, 15f)
        }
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
    fun aRowMovedByItsArrowStaysUnderTheFingerWhileTheListRunsOn() = runTest {
        for ((by, scrolled) in listOf(1 to 0f, -1 to 200f)) {
            val rows = stops(12).apply { this.scrolled = scrolled }.also { it.layOut() }
            play(rows) {
                val spot = rows.drawnTop("f".takeIf { by < 0 } ?: "c")
                val key = rows.at(spot + 32f)
                repeat(2) {
                    rows.state.nudge(key, by)
                    repeat(60) {
                        watch(rows)
                        assertEquals("It does not leave its spot", spot, rows.drawnTop(key), 1f)
                    }
                }
                assertFalse(rows.state.isAloft(key))
                assertEquals(scrolled + by * 128f, rows.scrolled, 0.5f)
            }
        }
    }

    /** A slow phone can lay the move out a few frames later. */
    @Test
    fun aRowStaysUnderTheFingerWhenItsMoveIsLaidOutLate() = runTest {
        val rows = stops(12)
        play(rows) {
            rows.state.nudge("c", 1)
            frames(6)
            watch(rows, frames = 60)
            assertEquals(128f, rows.drawnTop("c"), 0.5f)
            assertEquals(64f, rows.scrolled, 0.5f)
        }
    }

    /** At its end the list cannot run on, so the row goes the rest of the way. It never turns back on it. */
    @Test
    fun aRowMovedByItsArrowGoesTheRestOfTheWayItselfWhereTheListEnds() = runTest {
        val rows = stops(6)
        rows.scrolled = 114f
        rows.layOut()
        play(rows) {
            val before = rows.drawnTop("e")
            rows.state.nudge("e", 1)
            val way = List(60) {
                watch(rows)
                rows.drawnTop("e") - before
            }
            assertEquals(134f, rows.scrolled, 0.5f)
            assertEquals(44f, way.last(), 0.5f)
            way.zipWithNext { one, next -> assertTrue("$one, then $next", next > one - 1f) }
        }
    }

    /** Where the list cannot run on, the row that was passed lies under the finger by the time of the next tap. */
    @Test
    fun tapsOnOneSpotAllMoveTheSameRow() = runTest {
        for (rows in listOf(rows(6), stops(12))) for ((key, by) in listOf("b" to 1, "e" to -1)) {
            rows.order = rows.order.sorted()
            rows.scrolled = 0f
            rows.layOut()
            play(rows) {
                val spot = rows.drawnTop(key) + 40f
                val from = rows.order.indexOf(key)
                repeat(3) {
                    rows.state.tapArrow(rows.at(spot), by)
                    watch(rows, frames = 40)
                }
                assertEquals("$key tapped three times", from + 3 * by, rows.order.indexOf(key))
            }
        }
    }

    @Test
    fun aRowThatHasComeToItsLastPlaceIsNotSentBackByOneTapTooMany() = runTest {
        val rows = rows(5, allowed = 1..3)
        play(rows) {
            val spot = rows.drawnTop("b") + 50f
            repeat(6) {
                rows.state.tapArrow(rows.at(spot), 1)
                watch(rows, frames = 40)
            }
            assertEquals(listOf("a", "c", "d", "b", "e"), rows.order)
        }
    }

    /** Two taps can be waiting when a slow phone gets to them, and nothing is laid out between the two. */
    @Test
    fun everyTapCountsAlsoBeforeTheLastMoveIsLaidOut() = runTest {
        for ((key, by) in listOf("b" to 1, "e" to -1)) {
            val rows = rows(6)
            play(rows) {
                val from = rows.order.indexOf(key)
                repeat(2) { rows.state.tapArrow(key, by) }
                watch(rows, frames = 40)
                assertEquals("$key tapped twice", from + 2 * by, rows.order.indexOf(key))
            }
        }
    }

    @Test
    fun aRowCanBeCarriedOnBeforeItsLastMoveIsLaidOut() {
        val rows = rows(6)
        rows.state.tapArrow("b", 1)
        assertTrue(rows.state.lift("b"))
        rows.state.drag("b", 100f)
        rows.layOut()
        rows.state.drag("b", 0f)
        assertEquals("a c b d e f", rows.order.joinToString(" "))
    }

    /** Whoever scrolls looks for another row. The one that comes to rest where the last tap was is meant itself. */
    @Test
    fun onceAFingerHasScrolledAnArrowMovesItsOwnRow() {
        val list = LazyListState()
        val moves = mutableListOf<Pair<Int, Int>>()
        lateinit var state: ReorderState
        val content = @Composable {
            CompositionLocalProvider(
                LocalDensity provides Density(1f), LocalHapticFeedback provides Still, LocalViewConfiguration provides Still,
            ) {
                state = rememberReorderState(list, listOf("a", "b", "c", "d"), 0..3) { from, to -> moves += from to to }
            }
        }
        effectsTest(content) { frame ->
            val placements = listOf("a", "b", "c", "d").associateWith { RowPlacement() }
            placements.forEach { (key, placement) -> state.add(key, placement) }
            placements.getValue("b").placed(100f, 100)
            state.tapArrow("b", 1)
            frame()

            assertTrue((list.interactionSource as MutableInteractionSource).tryEmit(DragInteraction.Start()))
            frame()
            placements.getValue("b").placed(300f, 100)
            placements.getValue("a").placed(100f, 100)
            state.tapArrow("a", 1)
            assertEquals(listOf(1 to 2, 0 to 1), moves)
        }
    }

    /** Only the spot of the last tap is still meant for the row that moves, however soon another arrow is tapped. */
    @Test
    fun aTapOnAnotherArrowMovesTheRowItBelongsTo() = runTest {
        val running = stops(12)
        play(running) {
            running.state.tapArrow("c", 1)
            watch(running, frames = 40)
            assertEquals("The list ran on, so it lies above", 64f, running.drawnTop("d"), 0.5f)
            running.state.tapArrow("d", 1)
            watch(running, frames = 40)
            assertEquals(running.order.sorted(), running.order)
        }
        val still = rows(6)
        play(still) {
            val spot = still.drawnTop("b") + 50f
            repeat(3) {
                still.state.tapArrow(still.at(spot), 1)
                watch(still, frames = 40)
            }
            still.state.tapArrow("d", 1)
            watch(still, frames = 40)
            assertEquals("a c e d b f", still.order.joinToString(" "))
        }
    }

    @Test
    fun afterAPauseAnArrowMovesItsOwnRowAgain() = runTest {
        val rows = rows(5)
        play(rows) {
            rows.state.tapArrow("b", 1)
            watch(rows, frames = 40)
            pause(5_000)
            rows.state.tapArrow("c", 1)
            watch(rows, frames = 40)
            assertEquals("a b c d e", rows.order.joinToString(" "))
            // The other arrow is another wish, however soon.
            rows.state.tapArrow("b", -1)
            watch(rows, frames = 40)
            assertEquals("b a c d e", rows.order.joinToString(" "))
        }
    }

    /** The row that has come to lie at the spot of the last tap was never moved, and its arrow means itself. */
    @Test
    fun onceARowHasGoneOrComeAnArrowMovesItsOwnRow() {
        val moves = mutableListOf<Pair<Int, Int>>()
        val state = ReorderState(rows(1), 24f, 720f, 8f)
        fun show(vararg keys: String) {
            keys.forEachIndexed { place, key -> state.add(key, RowPlacement().apply { placed(place * 100f, 100) }) }
            state.update(keys.withIndex().associate { (place, key) -> key to place }, keys.indices) { from, to -> moves += from to to }
        }
        show("a", "b", "c", "d")
        state.tapArrow("b", 1)
        show("a", "c", "b", "d")
        show("a", "b", "d")
        // It lies where the first tap was made, and so does c in what follows.
        state.tapArrow("b", 1)
        show("a", "d", "b")
        show("a", "c", "d", "b")
        state.tapArrow("c", 1)
        assertEquals(listOf(1 to 2, 1 to 2, 1 to 2), moves)
    }

    /** A second finger can take out a row while the first one carries another, or that one itself. */
    @Test
    fun aRowInTheHandGoesOnFromItsNewPlaceOnceAnotherIsGone() {
        val rows = rows(5)
        val moves = mutableListOf<Pair<Int, Int>>()
        fun show(vararg keys: String) =
            rows.state.update(keys.withIndex().associate { (place, key) -> key to place }, keys.indices) { from, to -> moves += from to to }
        rows.state.lift("c")
        show("b", "c", "d", "e")
        rows.state.nudge("d", 1)
        assertEquals("one row is in the hand", emptyList<Pair<Int, Int>>(), moves)
        rows.state.drop("c")
        rows.state.nudge("c", 1)
        assertEquals(listOf(1 to 2), moves)

        rows.state.lift("d")
        show("b", "c", "e")
        assertFalse(rows.state.isAloft("d"))
        assertTrue("the hand is free again", rows.state.lift("c"))
    }

    /** A screen reader names the row it moves, so there is nothing to guess. */
    @Test
    fun aScreenReaderMovesTheRowItNames() = runTest {
        val rows = rows(5)
        play(rows) {
            rows.state.tapArrow("b", 1)
            watch(rows, frames = 10)
            rows.state.nudge("c", 1)
            watch(rows, frames = 40)
            assertEquals(rows.order.sorted(), rows.order)
        }
    }

    @Test
    fun onlyTheSameRowsInAnotherOrderCountAsReordered() {
        val state = ReorderState(rows(1), 24f, 720f, 8f)
        fun update(vararg keys: String) =
            state.update(keys.withIndex().associate { (place, key) -> key to place }, keys.indices) { _, _ -> }
        assertFalse(update("a", "b", "c"))
        assertFalse(update("a", "b", "c"))
        assertTrue(update("b", "a", "c"))
        assertFalse(update("b", "a"))
    }

    /** A phone that does not shake and tells a tap from a drag as phones do. */
    private object Still : HapticFeedback, ViewConfiguration {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
        override val longPressTimeoutMillis = 500L
        override val doubleTapTimeoutMillis = 300L
        override val doubleTapMinTimeMillis = 40L
        override val touchSlop = 8f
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

        /** As [frames], and the list lays out in each of them what has changed. */
        fun watch(rows: Rows, frames: Int = 1) = repeat(frames) {
            frames(1)
            rows.layOut()
        }

        /** Nobody touches anything for so long. */
        fun pause(millis: Long) {
            Snapshot.sendApplyNotifications()
            scope.advanceTimeBy(millis)
            scope.runCurrent()
        }
    }
}
