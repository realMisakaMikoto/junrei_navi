package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.design.ListWindow
import cn.anitabi.navigator.ui.design.ReorderState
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

    @Test
    fun theOrderTellsWhereTheWayBeginsAndEndsWhenThatIsNoPlaceOfTheTrip() {
        val fromAPlace = PlannerUiState(selectedPoints = points, draftOrder = points, startPointId = "p1")
        val places = points.map(PilgrimagePoint::id)
        assertEquals(places, fromAPlace.rows())
        assertEquals(places, fromAPlace.copy(endPolicy = EndPolicy.FIXED, fixedEndPointId = "p5").rows())
        assertEquals(places + BACK, fromAPlace.copy(endPolicy = EndPolicy.RETURN_TO_START).rows())

        val fromHere = fromAPlace.copy(startPointId = null, useCurrentLocation = true)
        assertEquals(listOf(HERE) + places, fromHere.rows())
        assertEquals(listOf(HERE) + places + BACK, fromHere.copy(endPolicy = EndPolicy.RETURN_TO_START).rows())
    }

    @Test
    fun aSinglePlaceIsAlwaysReachedFromWhereTheUserIs() {
        val alone = PlannerUiState(selectedPoints = points.take(1), draftOrder = points.take(1), startPointId = "p1")
        assertEquals(listOf(HERE, "p1"), alone.rows())
        assertEquals(listOf(HERE, "p1", BACK), alone.copy(endPolicy = EndPolicy.RETURN_TO_START).rows())
    }

    private fun PlannerUiState.rows(): List<Any?> =
        Rows().also { it.stopOrder(this, ReorderState(ListWindow(LazyListState()), edgeZone = 0f, fastestScroll = 0f)) }.keys

    /** A list that only notes which rows it is given. */
    private class Rows : LazyListScope {
        val keys = mutableListOf<Any?>()

        override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
            keys += key
        }

        override fun items(
            count: Int,
            key: ((index: Int) -> Any)?,
            contentType: (index: Int) -> Any?,
            itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
        ) {
            repeat(count) { keys += key?.invoke(it) }
        }
    }

    private companion object {
        const val HERE = "order:start"
        const val BACK = "order:back"
    }
}
