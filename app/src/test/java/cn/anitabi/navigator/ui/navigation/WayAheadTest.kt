package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.core.navigation.routeLine
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.running
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How far places lie from what is left of a trip. A hundredth of a degree is about 1.1 kilometres. */
class WayAheadTest {
    private val first = at(0.00)
    private val second = at(0.01)
    private val third = at(0.02)
    private val trip = NavigationFixtures.plan(legs = listOf(leg(first, second, "a"), leg(second, third, "b")))

    @Test
    fun `a long way tells the same distance as one looked at point by point`() {
        val random = Random(7)
        val way = (1..1_000).runningFold(GeoPoint(35.0, 139.0)) { from, _ ->
            GeoPoint(from.latitude + random.nextDouble(-0.001, 0.0015), from.longitude + random.nextDouble(-0.001, 0.0015))
        }
        val inPieces = WayAhead(listOf(way))
        val whole = RouteLine(way)
        repeat(300) {
            val place = GeoPoint(35.0 + random.nextDouble(-0.2, 0.6), 139.0 + random.nextDouble(-0.2, 0.6))
            assertEquals(requireNotNull(whole.locate(place)).offsetMeters, requireNotNull(inPieces.metersTo(place)), 0.01)
        }
    }

    @Test
    fun `a way of one point is a way, and no way tells nothing`() {
        assertEquals(1_112.0, requireNotNull(WayAhead(listOf(listOf(first))).metersTo(second)), 1.0)
        assertNull(WayAhead(emptyList()).metersTo(second))
        assertNull(WayAhead(listOf(emptyList())).metersTo(second))
    }

    @Test
    fun `what the user has already passed does not count`() {
        val besideTheStart = at(0.001)
        assertEquals("before the first position", 0.0, trip.metersTo(besideTheStart, NavigationState.NAVIGATING), 1.0)
        val halfWay = trip.legs.first().routeLine().locate(at(0.005))
        assertEquals(445.0, trip.metersTo(besideTheStart, NavigationState.NAVIGATING) { it.copy(routePosition = halfWay) }, 1.0)
    }

    @Test
    fun `at a place the way begins there`() {
        for (state in listOf(NavigationState.DWELLING, NavigationState.NEXT_STOP)) {
            assertEquals("$state", 1_112.0, trip.metersTo(first, state), 1.0)
            assertEquals("$state", 0.0, trip.metersTo(at(0.015), state), 1.0)
            assertEquals("$state at the last place", 556.0, trip.metersTo(at(0.015), state, legIndex = 1), 1.0)
        }
    }

    @Test
    fun `of a ride only the stations ahead count`() {
        val byTrain = trip.copy(
            legs = trip.legs.map { it.copy(mode = TravelMode.TRANSIT, transit = TransitLegDetails(vehicleMode = "TRAIN")) },
            mode = TravelMode.TRANSIT,
        )
        assertEquals("the station left behind", 1_112.0, byTrain.metersTo(first, NavigationState.NAVIGATING), 1.0)
        assertEquals("between two stations", 556.0, byTrain.metersTo(at(0.015), NavigationState.NAVIGATING), 1.0)
        assertEquals("the station after the next", 0.0, byTrain.metersTo(third, NavigationState.NAVIGATING), 1.0)
    }

    @Test
    fun `a map app keeps its way to itself, so its places count`() {
        val inMapApp = trip.copy(legs = trip.legs.map { it.copy(geometry = emptyList()) }, externalMap = ExternalMapApp.GOOGLE_MAPS)
        for (state in listOf(NavigationState.NAVIGATING, NavigationState.DWELLING, NavigationState.NEXT_STOP)) {
            assertEquals("$state", 1_112.0, inMapApp.metersTo(first, state), 1.0)
            assertEquals("$state", 556.0, inMapApp.metersTo(at(0.015), state), 1.0)
        }
    }

    @Test
    fun `before the first leg all of them are ahead, and without a route there is no way`() {
        assertEquals(0.0, trip.metersTo(first, NavigationState.DWELLING, legIndex = -1), 1.0)
        val waiting = running(trip.copy(legs = emptyList()), NavigationState.DWELLING, legIndex = -1)
        assertNull(wayAhead(requireNotNull(waiting.plan), waiting).metersTo(first))
    }

    private fun at(degreesNorth: Double) = GeoPoint(35.0 + degreesNorth, 139.0)

    private fun leg(from: GeoPoint, to: GeoPoint, destination: String): TourLeg =
        NavigationFixtures.walk().copy(from = from, to = to, geometry = listOf(from, to), destinationPointId = destination)

    private fun TourPlan.metersTo(
        place: GeoPoint,
        state: NavigationState,
        legIndex: Int = 0,
        change: (NavigationRuntimeState) -> NavigationRuntimeState = { it },
    ): Double = requireNotNull(wayAhead(this, change(running(this, state, legIndex))).metersTo(place))
}
