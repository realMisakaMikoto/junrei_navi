package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.followFraming
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** On foot the map turns with the user. In a vehicle north stays up, as nobody steers by the map there. */
class OnFootTest {
    private val departure = Instant.parse("2026-12-27T01:00:00Z")
    private val before = departure.minusSeconds(60)
    private val after = departure.plusSeconds(60)
    private val station = NavigationFixtures.start.coordinate
    private val away = GeoPoint(station.latitude + 0.01, station.longitude)
    private val train = TransitLegDetails("RAIL", "琵琶湖线", departureTime = departure.toString())
    private val plan = with(NavigationFixtures) { transitPlan(walk(), ride(train), walk(to = a), taxi(to = b)) }

    private fun at(legIndex: Int, location: GeoPoint? = station, boarding: Boarding = Boarding.UNKNOWN, isStale: Boolean = false) =
        NavigationFixtures.running(plan, NavigationState.NAVIGATING, legIndex)
            .copy(currentLocation = location, boarding = boarding, isLocationStale = isStale)

    @Test
    fun `the walks of a transit trip are on foot, and a taxi is not`() {
        assertTrue(isOnFoot(plan, at(0), before))
        assertTrue(isOnFoot(plan, at(2, away), after))
        assertFalse(isOnFoot(plan, at(3, away), after))
    }

    @Test
    fun `whoever waits for the ride is on foot until it takes them away`() {
        assertTrue(isOnFoot(plan, at(1), before))
        assertTrue("a late one", isOnFoot(plan, at(1), after))
        assertFalse("seen on the way", isOnFoot(plan, at(1, boarding = Boarding.ABOARD), after))
        assertFalse(isOnFoot(plan, at(1, away), after))
        assertTrue("it left without them", isOnFoot(plan, at(1, away, Boarding.MISSED), after))
    }

    @Test
    fun `underground the clock tells it`() {
        assertTrue(isOnFoot(plan, at(1, isStale = true), before))
        assertFalse(isOnFoot(plan, at(1, isStale = true), after))
        assertFalse(isOnFoot(plan, at(1, location = null), before))
        val untimed = with(NavigationFixtures) { transitPlan(walk(), ride(train.copy(departureTime = null)), walk(to = a)) }
        assertFalse("nobody knows when it left", isOnFoot(untimed, at(1, isStale = true).copy(plan = untimed), before))
    }

    @Test
    fun `the map turns with the user on foot and stays north up in the train`() {
        fun framing(legIndex: Int, location: GeoPoint, isHeadingUp: Boolean = true) =
            mapGuidance(plan, at(legIndex, location), NavigationKind.TRANSIT, GuidanceView.FOLLOW, isHeadingUp, now = after).framing

        assertEquals(followFraming(TravelMode.WALK, isHeadingUp = true), framing(0, station))
        assertEquals("the user's own choice", followFraming(TravelMode.WALK, isHeadingUp = false), framing(0, station, isHeadingUp = false))
        val inTheTrain = framing(1, away)
        assertFalse(inTheTrain.isHeadingUp)
        assertEquals(followFraming(TravelMode.TRANSIT, isHeadingUp = false), inTheTrain)
    }

    @Test
    fun `the button is there where it does something`() {
        assertTrue(canTurnMap(plan, at(0), NavigationKind.TRANSIT, before))
        assertFalse("in the train", canTurnMap(plan, at(1, away), NavigationKind.TRANSIT, after))
        assertFalse("not under way", canTurnMap(plan, at(0).copy(isRunning = false), NavigationKind.TRANSIT, before))
        assertFalse(canTurnMap(plan, at(0), NavigationKind.AT_STOP, before))
        val byCar = NavigationFixtures.plan(mode = TravelMode.DRIVE)
        assertTrue(canTurnMap(byCar, NavigationFixtures.running(byCar, NavigationState.NAVIGATING), NavigationKind.ROAD, before))
    }

    @Test
    fun `a trip in a map app keeps north up`() {
        val handedOver = plan.copy(externalMap = ExternalMapApp.entries.first())
        val shown = mapGuidance(handedOver, at(0).copy(plan = handedOver), NavigationKind.EXTERNAL, GuidanceView.FOLLOW, isHeadingUp = true, now = before)
        assertFalse(shown.framing.isHeadingUp)
        assertFalse(canTurnMap(handedOver, at(0), NavigationKind.EXTERNAL, before))
    }
}
