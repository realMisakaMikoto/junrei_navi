package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Which trip the service means when it is told to stop, and what it leaves on screen when it goes. */
class NavigationServiceRulesTest {
    private val trip = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b"))
    private val otherTrip = trip.copy(id = "other")

    @Test
    fun `the trip a service has is the one that is ended`() {
        assertEquals("trip", tripToStop(heldTourId = "trip", shown = trip, rememberedTourId = "trip"))
        assertEquals("trip", tripToStop(heldTourId = "trip", shown = otherTrip.forExternalMap(), rememberedTourId = "other"))
        assertEquals("trip", tripToStop(heldTourId = "trip", shown = null, rememberedTourId = null))
    }

    @Test
    fun `a trip that failed before a service had it is ended as well`() {
        // As after a cold start whose places have no map: nothing is remembered then.
        assertEquals("trip", tripToStop(heldTourId = null, shown = trip, rememberedTourId = null))
        assertEquals("trip", tripToStop(heldTourId = null, shown = trip, rememberedTourId = "other"))
        assertEquals("other", tripToStop(heldTourId = null, shown = null, rememberedTourId = "other"))
    }

    @Test
    fun `nothing is ended without a trip, nor a trip that a map app guides`() {
        assertNull(tripToStop(heldTourId = null, shown = null, rememberedTourId = null))
        assertNull(tripToStop(heldTourId = null, shown = trip.forExternalMap(), rememberedTourId = "trip"))
    }

    @Test
    fun `a service that goes takes only its own trip off the road`() {
        val running = NavigationRuntimeState(plan = trip, isRunning = true, isRerouting = true, isPreparing = true, errorMessage = "why")

        assertEquals(NavigationRuntimeState(plan = trip, errorMessage = "why"), navigationRuntimeAfterServiceEnded(running, "trip"))
        assertSame("Another service has taken up this one", running, navigationRuntimeAfterServiceEnded(running, "other"))
        assertSame(running, navigationRuntimeAfterServiceEnded(running, null))

        val nothingShown = NavigationRuntimeState(isPreparing = true)
        assertEquals(NavigationRuntimeState(), navigationRuntimeAfterServiceEnded(nothingShown, "trip"))
    }
}
