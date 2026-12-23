package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.a
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.b
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.plan
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.start
import org.junit.Assert.assertEquals
import org.junit.Test

/** What stands before the first and after the last place of a trip. */
class TripEndsTest {
    private val fromHere = plan().copy(initialStart = GeoPoint(0.9, 0.9))
    private val fromPlace = plan().copy(initialStart = start.coordinate)

    @Test
    fun `a trip from the user's position begins where they are until they have set out`() {
        assertEquals(TripEnds(start = "当前位置"), StoredTourV2.from(fromHere, null).ends())
        val stopped = NavigationProgress(fromHere.id, legIndex = 1, completedPointIds = setOf(start.id))
        assertEquals(TripEnds(start = "出发时的位置"), StoredTourV2.from(fromHere, stopped).ends())
        val ended = NavigationProgress(fromHere.id, state = NavigationState.ENDED)
        assertEquals(TripEnds(start = "出发时的位置"), StoredTourV2.from(fromHere, ended).ends())
        assertEquals(TripEnds(start = "出发时的位置"), fromHere.endsOnTheWay())
    }

    @Test
    fun `a trip from one of its places begins with that place`() {
        assertEquals(TripEnds(), StoredTourV2.from(fromPlace, null).ends())
        assertEquals(TripEnds(), fromPlace.endsOnTheWay())
        // Planned again on the way, the route no longer holds the place the trip began at.
        val plannedAgain = fromPlace.copy(orderedPoints = listOf(b))
        val reached = NavigationProgress(fromPlace.id, completedPointIds = linkedSetOf(start.id, a.id))
        assertEquals(TripEnds(), StoredTourV2.from(plannedAgain, reached).ends())
        assertEquals(TripEnds(), plannedAgain.endsOnTheWay())
    }

    @Test
    fun `a round trip says that it leads back, in the words of the screen it is on`() {
        val roundTrip = fromPlace.copy(endPolicy = EndPolicy.RETURN_TO_START)
        assertEquals(TripEnds(back = "回到出发点"), StoredTourV2.from(roundTrip, null).ends())
        assertEquals(TripEnds(back = "回到起点"), roundTrip.endsOnTheWay())
    }
}
