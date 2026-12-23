package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.isExternalMapFailure
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemainingRouteTest {
    private val waiting = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b")).copy(legs = emptyList())
    private val planned = testTrip(TravelMode.WALK, walkLeg(to = "b"))
    private val here = GeoPoint(35.001, 139.0)

    /** What happened, in the order it happened. */
    private val course = mutableListOf<String>()

    @Test
    fun `while the position and the route are awaited it says for which of the two`() {
        assertSame(planned, planRest(reached = setOf("a")))

        assertEquals(
            listOf(NavigationMessageCopy.LOCATING, "locate", NavigationMessageCopy.PLANNING, "replan from $here"),
            course,
        )
    }

    @Test
    fun `without a network it says so at once instead of looking for the position first`() {
        val failure = assertThrows(ApiException.Network::class.java) { planRest(isOffline = true) }

        assertEquals(listOf(NavigationMessageCopy.LOCATING), course)
        assertEquals(RouteErrorCopy.OFFLINE, navigationFailureMessage(failure, isOffline = true))
        assertTrue("a map app may have the map of the place", isExternalMapFailure(failure))
    }

    @Test
    fun `a trip that leads nowhere any more needs no network`() {
        planRest(reached = setOf("a", "b"), isOffline = true)

        assertTrue("replan from $here" in course)
    }

    private fun planRest(reached: Set<String> = emptySet(), isOffline: Boolean = false): TourPlan = runBlocking {
        planRemainingRoute(
            plan = waiting,
            completedPointIds = reached,
            isOffline = { isOffline },
            locate = { course += "locate"; here },
            replan = { from -> course += "replan from $from"; planned },
            say = course::add,
        )
    }
}
