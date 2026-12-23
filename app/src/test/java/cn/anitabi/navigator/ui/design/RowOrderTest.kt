package cn.anitabi.navigator.ui.design

import org.junit.Assert.assertEquals
import org.junit.Test

class RowOrderTest {
    /** Rows of these heights right under each other, without the held one. */
    private fun rows(heights: List<Int>, held: Int): List<RowSlot> {
        var top = 0f
        return heights.mapIndexed { place, height -> RowSlot(place, top, height).also { top += height } }.filter { it.place != held }
    }

    @Test
    fun aRowMovesOnceItsLeadingEdgeHasPassedTheMiddleOfTheNextOne() {
        val heights = List(5) { 100 }
        val others = rows(heights, held = 1)
        assertEquals(1, placeOfHeldRow(1, top = 100f, height = 100, others, 0..4))
        assertEquals(1, placeOfHeldRow(1, top = 149f, height = 100, others, 0..4))
        assertEquals(2, placeOfHeldRow(1, top = 151f, height = 100, others, 0..4))
        assertEquals(1, placeOfHeldRow(1, top = 51f, height = 100, others, 0..4))
        assertEquals(0, placeOfHeldRow(1, top = 49f, height = 100, others, 0..4))
    }

    @Test
    fun aQuickFingerPassesSeveralRowsAtOnce() {
        val heights = List(6) { 100 }
        // 320 pixels, the drag that used to move a row by one place.
        assertEquals(4, placeOfHeldRow(1, top = 420f, height = 100, rows(heights, held = 1), 0..5))
        assertEquals(0, placeOfHeldRow(4, top = 0f, height = 100, rows(heights, held = 4), 0..5))
    }

    @Test
    fun fixedPlacesAreNeverTaken() {
        val heights = List(5) { 100 }
        assertEquals(1, placeOfHeldRow(2, top = -500f, height = 100, rows(heights, held = 2), 1..3))
        assertEquals(3, placeOfHeldRow(2, top = 900f, height = 100, rows(heights, held = 2), 1..3))
        assertEquals(2, placeOfHeldRow(2, top = 900f, height = 100, rows(heights, held = 2), IntRange.EMPTY))
    }

    /** Whatever the heights, a row that has just changed places is not sent straight back. */
    @Test
    fun rowsOfDifferentHeightsDoNotSwapToAndFro() {
        val sizes = listOf(56, 64, 90, 152)
        for (held in sizes) for (next in sizes) {
            for (top in 0..next step 3) {
                val before = placeOfHeldRow(0, top.toFloat(), held, rows(listOf(held, next), held = 0), 0..1)
                val order = if (before == 0) listOf(held, next) else listOf(next, held)
                val after = placeOfHeldRow(before, top.toFloat(), held, rows(order, held = before), 0..1)
                assertEquals("a row of $held held at $top beside one of $next", before, after)
            }
        }
    }

    @Test
    fun theListRunsFasterTheDeeperARowReachesIntoItsEdge() {
        fun speed(top: Float, travelled: Float) =
            edgeSpeed(top, height = 60, windowHeight = 400f, travelled = travelled, zone = 20f, fastest = 700f)
        assertEquals(0f, speed(top = 200f, travelled = 50f), 0f)
        assertEquals(350f, speed(top = 330f, travelled = 50f), 0.5f)
        assertEquals(700f, speed(top = 340f, travelled = 50f), 0.5f)
        assertEquals(700f, speed(top = 500f, travelled = 50f), 0.5f)
        assertEquals(-350f, speed(top = 10f, travelled = -50f), 0.5f)
        assertEquals(-700f, speed(top = -80f, travelled = -50f), 0.5f)
    }

    @Test
    fun aRowLiftedAtAnEdgeDoesNotScrollTheListAwayFromTheFinger() {
        fun speed(top: Float, travelled: Float) =
            edgeSpeed(top, height = 60, windowHeight = 400f, travelled = travelled, zone = 20f, fastest = 700f)
        assertEquals(0f, speed(top = 340f, travelled = 0f), 0f)
        assertEquals(0f, speed(top = 335f, travelled = -5f), 0f)
        assertEquals(0f, speed(top = 5f, travelled = 5f), 0f)
    }

    /** The lowest row in sight is nearly always cut by the edge, so it reaches deep into it before anyone has moved it. */
    @Test
    fun onlyWhatTheFingerAddsMakesTheListRunUnderARowThatLayAtTheEdge() {
        fun speed(top: Float, travelled: Float) =
            edgeSpeed(top, height = 60, windowHeight = 400f, travelled = travelled, zone = 20f, fastest = 700f)
        assertEquals(35f, speed(top = 371f, travelled = 1f), 0.5f)
        assertEquals(-35f, speed(top = -31f, travelled = -1f), 0.5f)
        assertEquals(350f, speed(top = 380f, travelled = 10f), 0.5f)
        assertEquals(-700f, speed(top = -60f, travelled = -30f), 0.5f)
    }
}
