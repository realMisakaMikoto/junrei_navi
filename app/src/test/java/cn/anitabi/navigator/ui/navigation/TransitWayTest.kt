package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.saveable.SaverScope
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The way to the next place, made of walks and rides, and which part of it the card is about. */
class TransitWayTest {
    private val fixtures = NavigationFixtures
    private val subway = TransitLegDetails("SUBWAY", line = "丸之内线", departureStop = "南站", arrivalStop = "北站")
    private val bus = TransitLegDetails("BUS", line = "7", departureStop = "北站", arrivalStop = "东站")

    /** To the first place by two rides, to the second on foot; the first walk comes in two pieces. */
    private val trip = with(fixtures) {
        transitPlan(walk(), walk(), ride(subway), ride(bus), walk(to = a), walk(to = b))
    }

    @Test
    fun `the way to the next place ends where a place is reached`() {
        assertEquals(trip.legs.take(5), trip.legsToNextPlace(0))
        assertEquals(trip.legs.drop(5), trip.legsToNextPlace(5))
        assertEquals("a stay at the start", trip.legs.take(5), trip.legsToNextPlace(-1))
        assertEquals(emptyList<TourLeg>(), trip.legsToNextPlace(6))
        val round = trip.copy(legs = trip.legs + fixtures.walk() + fixtures.ride(bus))
        assertEquals("the way back to the start ends with the trip", 2, round.legsToNextPlace(6).size)
    }

    @Test
    fun `the card has the ride the walk leads to, then the one under way, and none on the last walk`() {
        assertEquals(CardRide(subway, isUnderWay = false), ride(legIndex = 0))
        assertEquals(CardRide(subway, isUnderWay = false), ride(legIndex = 1))
        assertEquals(CardRide(subway, isUnderWay = true), ride(legIndex = 2))
        assertEquals(CardRide(bus, isUnderWay = true), ride(legIndex = 3))
        assertNull(ride(legIndex = 4))
        assertNull("a walk to the next place has no ride", ride(legIndex = 5))
        assertNull("at a place the card says what comes next", ride(legIndex = 4, state = NavigationState.DWELLING))
        assertNull("the trip is over", ride(legIndex = 5, state = NavigationState.COMPLETED))
    }

    @Test
    fun `a bus in China is waited for until the user sits in it`() {
        val inChina = with(fixtures) {
            transitPlan(walk(), ride(bus).copy(provider = MapProvider.AMAP), walk(), ride(subway), walk(to = a))
        }.copy(mapProvider = MapProvider.AMAP)
        fun waitedFor(legIndex: Int, plan: TourPlan = inChina, change: NavigationRuntimeState.() -> NavigationRuntimeState = { this }) =
            waitingBusLeg(plan, fixtures.running(plan, NavigationState.NAVIGATING, legIndex).change())?.transit
        assertEquals("on the walk to it", bus, waitedFor(0))
        assertEquals("at its stop", bus, waitedFor(1))
        assertNull("aboard", waitedFor(1) { copy(boarding = Boarding.ABOARD) })
        assertNull("boarded before the walking leg changed", waitedFor(0) { copy(boarding = Boarding.ABOARD) })
        assertNull("not guiding a trip yet", waitedFor(0) { copy(progress = null) })
        assertNull("still in the one before", waitedFor(1) { copy(isOnEarlierRide = true) })
        assertNull("the metro", waitedFor(2))
        val trolleybus = bus.copy(vehicleMode = "TRANSIT")
        val unknown = with(fixtures) {
            transitPlan(ride(trolleybus).copy(provider = MapProvider.AMAP), walk(to = a))
        }.copy(mapProvider = MapProvider.AMAP)
        assertEquals("a kind the server does not know, as line 20 in Shanghai", trolleybus, waitedFor(0, unknown))
        assertNull("the last walk", waitedFor(4))
        assertEquals("planned by Baidu", bus, waitedFor(0, inChina.copy(mapProvider = MapProvider.BAIDU)))
        assertNull("the trip was stopped", waitedFor(0) { copy(isRunning = false) })
        assertNull("another country", waitedFor(0, inChina.copy(mapProvider = MapProvider.GOOGLE)))
    }

    @Test
    fun `on a trip that was stopped no ride is under way, and the one to the place it is at is over`() {
        val direct = with(fixtures) { transitPlan(ride(subway).copy(destinationPointId = a.id), walk(), ride(bus), walk(to = b)) }
        fun stopped(state: NavigationState) = cardRide(direct, fixtures.running(direct, state).copy(isRunning = false))
        assertEquals(CardRide(subway, isUnderWay = false), stopped(NavigationState.NAVIGATING))
        assertEquals(CardRide(bus, isUnderWay = false), stopped(NavigationState.DWELLING))
    }

    /** "结束" was used at the place: what is saved is the leg that led there, and that the place is reached. */
    @Test
    fun `a trip stopped at a place has the ride to the next one`() {
        val direct = with(fixtures) { transitPlan(ride(subway).copy(destinationPointId = a.id), walk(), ride(bus), walk(to = b)) }
        val stay = requireNotNull(fixtures.running(direct, NavigationState.DWELLING).progress).copy(completedPointIds = setOf("start", "a"))
        val stopped = NavigationRuntimeState(plan = direct, progress = direct.stoppedAt(stay))
        assertEquals(NavigationState.PLANNED, stopped.progress?.state)
        assertEquals(CardRide(bus, isUnderWay = false), cardRide(direct, stopped))
        assertEquals("b", headedForId(direct, stopped))
    }

    @Test
    fun `a new part of the trip begins with the ride and with the next place`() {
        assertEquals("the same walk goes on", part(legIndex = 0), part(legIndex = 1))
        val parts = listOf(part(legIndex = 1), part(legIndex = 2), part(legIndex = 3), part(legIndex = 4), part(legIndex = 5))
        assertEquals("each of the rest is another", parts.size, parts.map(CardPart::hashCode).distinct().size)

        val external = trip.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertNotEquals("in a map app every place is a part", part(0, external), part(1, external))
    }

    @Test
    fun `the same ride at another time is no new part`() {
        val atThree = "2026-12-22T15:00:00+09:00"
        val later = trip.copy(legs = trip.legs.map { it.copy(transit = it.transit?.copy(departureTime = atThree)) })
        assertEquals(part(legIndex = 1), part(legIndex = 1, plan = later))
        val withoutTheWalkBehind = trip.copy(legs = trip.legs.drop(2))
        assertEquals("planned again on the way", part(legIndex = 2), part(legIndex = 0, plan = withoutTheWalkBehind))
    }

    @Test
    fun `a list that comes back stays where it was only within the same part`() {
        val saved = with(partScrollSaver(part = 1)) { SaverScope { true }.save(ScrollState(120)) }
        assertEquals(120, partScrollSaver(part = 1).restore(requireNotNull(saved))?.value)
        assertNull("the next part began while the screen was away", partScrollSaver(part = 2).restore(saved))
    }

    private fun ride(legIndex: Int, state: NavigationState = NavigationState.NAVIGATING) =
        cardRide(trip, fixtures.running(trip, state, legIndex))

    private fun part(legIndex: Int, plan: TourPlan = trip) =
        cardPart(plan, fixtures.running(plan, NavigationState.NAVIGATING, legIndex))
}
