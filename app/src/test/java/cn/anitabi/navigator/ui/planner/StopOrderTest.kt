package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import org.junit.Assert.assertEquals
import org.junit.Test

class StopOrderTest {
    private val points = (1..5).map { PilgrimagePoint("p$it", "第${it}处", GeoPoint(35.0 + it / 100.0, 135.0)) }

    /** The list never offers a move the planner would refuse, and hides none it would accept. */
    @Test
    fun theListOffersExactlyTheMovesThePlannerAccepts() {
        for (count in 0..points.size) for (start in listOf(null, "p1", "p3")) for (end in EndPolicy.entries) {
            val state = PlannerUiState(draftOrder = points.take(count), startPointId = start, endPolicy = end)
            val movable = state.movablePlaces()
            for (from in 0 until count) for (to in 0 until count) {
                assertEquals(
                    "$from to $to of $count, start $start, end $end",
                    state.canMove(from, to),
                    from in movable && to in movable,
                )
            }
        }
    }

    @Test
    fun aChosenStartAndEndAreFixed() {
        val state = PlannerUiState(draftOrder = points, startPointId = "p1", endPolicy = EndPolicy.FIXED)
        assertEquals(1..3, state.movablePlaces())
        assertEquals(0..4, state.copy(startPointId = null, endPolicy = EndPolicy.OPEN).movablePlaces())
    }
}
