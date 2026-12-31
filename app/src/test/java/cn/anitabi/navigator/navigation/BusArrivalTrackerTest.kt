package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendCoordinate
import cn.anitabi.navigator.data.network.backend.BackendTransitLiveResponse
import cn.anitabi.navigator.data.network.backend.SelectedTransitLiveApi
import cn.anitabi.navigator.data.network.backend.TransitLiveApi
import cn.anitabi.navigator.data.network.backend.TransitLiveRequest
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import cn.anitabi.navigator.ui.navigation.waitingBusLeg
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BusArrivalTrackerTest {
    private val asked = mutableListOf<TransitLiveRequest>()
    private var answer: suspend () -> BackendTransitLiveResponse = { BackendTransitLiveResponse(etaSeconds = 200, observedAt = OBSERVED_AT) }
    private val api = TransitLiveApi { request ->
        asked += request
        answer()
    }
    private val bus = MutableStateFlow<LiveBusKey?>(null)

    @Test
    fun `nothing is asked without a bus or while the page is not in front`() = runTest {
        val tracker = tracker()
        tracker.setVisible(true)
        advanceTimeBy(HALF_A_MINUTE)
        tracker.setVisible(false)
        bus.value = key("7路")
        advanceTimeBy(HALF_A_MINUTE)
        assertEquals(0, asked.size)
        assertNull(tracker.arrival.value)
    }

    @Test
    fun `a bus is asked about at once and then every half a minute`() = runTest {
        val tracker = tracker()
        tracker.setVisible(true)
        bus.value = key("7路")
        runCurrent()
        assertEquals(LiveBusArrivalUi(key("7路"), 200, 0, OBSERVED_AT), tracker.arrival.value)
        advanceTimeBy(HALF_A_MINUTE - 1)
        assertEquals(1, asked.size)
        answer = { BackendTransitLiveResponse(etaSeconds = 160, stopsAway = 3) }
        advanceTimeBy(2)
        assertEquals(2, asked.size)
        assertEquals(160L, tracker.arrival.value?.etaSeconds)
        assertEquals(3, tracker.arrival.value?.stopsAway)
        assertEquals(HALF_A_MINUTE, tracker.arrival.value?.receivedAtElapsedRealtime)
    }

    @Test
    fun `another bus begins with nothing and is asked about at once`() = runTest {
        val tracker = tracker()
        tracker.setVisible(true)
        bus.value = key("7路")
        runCurrent()
        answer = { awaitCancellation() }
        bus.value = key("8路")
        runCurrent()
        assertNull(tracker.arrival.value)
        assertEquals(listOf("7路", "8路"), asked.map { it.lineName })
    }

    @Test
    fun `it ends when the user gets on and when the page is left`() = runTest {
        val tracker = tracker()
        val ends = listOf<() -> Unit>({ bus.value = null }, { tracker.setVisible(false) })
        ends.forEach { end ->
            bus.value = key("7路")
            tracker.setVisible(true)
            runCurrent()
            assertNotNull(tracker.arrival.value)
            val before = asked.size
            end()
            runCurrent()
            assertNull(tracker.arrival.value)
            advanceTimeBy(HALF_A_MINUTE * 4)
            assertEquals(before, asked.size)
        }
    }

    @Test
    fun `an answer without a time takes the old one away`() = runTest {
        val tracker = tracker()
        tracker.setVisible(true)
        bus.value = key("7路")
        runCurrent()
        answer = { BackendTransitLiveResponse() }
        advanceTimeBy(HALF_A_MINUTE + 1)
        assertNull(tracker.arrival.value)
    }

    @Test
    fun `after a failure the last answer stays until it is 45 seconds old, and asking goes on`() = runTest {
        val tracker = tracker()
        tracker.setVisible(true)
        bus.value = key("7路")
        runCurrent()
        answer = { throw ApiException.Network(IOException("offline")) }
        advanceTimeBy(44_999)
        assertEquals(2, asked.size)
        assertEquals(200L, tracker.arrival.value?.etaSeconds)
        advanceTimeBy(2)
        assertNull(tracker.arrival.value)
        answer = { BackendTransitLiveResponse(etaSeconds = 90) }
        advanceTimeBy(HALF_A_MINUTE)
        assertEquals(90L, tracker.arrival.value?.etaSeconds)
    }

    @Test
    fun `an answer that does not come does not keep the last one for longer`() = runTest {
        val tracker = tracker()
        tracker.setVisible(true)
        bus.value = key("7路")
        runCurrent()
        answer = { awaitCancellation() }
        advanceTimeBy(45_001)
        assertNull(tracker.arrival.value)
    }

    @Test
    fun `who uses their own keys or server gets no minutes and the official server hears nothing`() = runTest {
        for (source in listOf(RouteSource.OWN_KEYS, RouteSource.OWN_SERVER)) {
            val tracker = tracker(SelectedTransitLiveApi(source = { source }, official = { api }))
            tracker.setVisible(true)
            bus.value = key("7路")
            advanceTimeBy(HALF_A_MINUTE * 2)
            assertNull(tracker.arrival.value)
        }
        assertEquals(0, asked.size)
    }

    @Test
    fun `AMap and Baidu buses are asked about in the same way, and those of others are not`() = runTest {
        val planned = listOf(
            MapProvider.AMAP to MapProvider.AMAP,
            MapProvider.AMAP to MapProvider.BAIDU,
            MapProvider.BAIDU to MapProvider.BAIDU,
        )
        for ((planProvider, busProvider) in planned) {
            val state = MutableStateFlow(waiting(planProvider, busProvider))
            val tracker = tracker(buses = state.map { now -> waitingBusLeg(requireNotNull(now.plan), now)?.liveBusKey() })
            tracker.setVisible(true)
            runCurrent()
            assertEquals(200L, tracker.arrival.value?.etaSeconds)
            assertEquals(busProvider, tracker.arrival.value?.legKey?.provider)
            state.value = state.value.copy(boarding = Boarding.ABOARD)
            runCurrent()
            assertNull(tracker.arrival.value)
        }
        assertEquals(listOf(REQUEST, REQUEST, REQUEST), asked)
        for (provider in listOf(MapProvider.GOOGLE, MapProvider.TRANSITOUS)) {
            assertNull(waiting(provider, provider).let { waitingBusLeg(requireNotNull(it.plan), it) })
            assertNull(waiting(MapProvider.AMAP, provider).let { waitingBusLeg(requireNotNull(it.plan), it) })
            assertNull(leg(provider).liveBusKey())
        }
    }

    @Test
    fun `switching source cancels polling and clears the previous result immediately`() = runTest {
        val source = MutableStateFlow(RouteSource.OFFICIAL)
        val tracker = BusArrivalTracker(backgroundScope, api, bus, { currentTime }, source = source)
        bus.value = key("7路")
        tracker.setVisible(true)
        runCurrent()
        assertNotNull(tracker.arrival.value)
        source.value = RouteSource.OWN_SERVER
        runCurrent()
        assertNull(tracker.arrival.value)
        advanceTimeBy(90_000)
        assertEquals(1, asked.size)
        source.value = RouteSource.OFFICIAL
        runCurrent()
        assertEquals(2, asked.size)
    }

    @Test
    fun `a repeated observation does not restart the expiry timer`() = runTest {
        val tracker = tracker()
        bus.value = key("7路")
        tracker.setVisible(true)
        advanceTimeBy(45_001)
        assertEquals(2, asked.size)
        assertNull(tracker.arrival.value)
    }

    @Test
    fun `a bus with a name missing cannot be asked about, but one without a direction can`() {
        fun keyOf(change: TransitLegDetails.() -> TransitLegDetails) = leg(MapProvider.AMAP, RIDE.change()).liveBusKey()
        assertNull(keyOf { copy(line = null) })
        assertNull(keyOf { copy(departureStop = " ") })
        assertNull(keyOf { copy(arrivalStop = null) })
        assertNull("longer than the server takes", keyOf { copy(line = "路".repeat(81)) })
        assertNull(requireNotNull(keyOf { copy(direction = "") }).request.direction)
        assertNull("a walk", NavigationFixtures.walk().liveBusKey())
    }

    @Test
    fun `a planned ride supplies its own stop count for matching loops`() {
        val bus = leg(MapProvider.BAIDU, RIDE.copy(line = "146路外圈", stopCount = 4))
        assertEquals(4, bus.liveBusKey()?.request?.stopCount)
        assertNull(leg(MapProvider.BAIDU, RIDE.copy(stopCount = 0)).liveBusKey()?.request?.stopCount)
    }

    @Test
    fun `the time left runs by the clock of the phone since its start`() {
        val arrival = LiveBusArrivalUi(key("7路"), etaSeconds = 125, receivedAtElapsedRealtime = 10_000, observedAt = null)
        assertEquals(125, arrival.secondsLeft(10_000))
        assertEquals(115, arrival.secondsLeft(20_000))
        assertEquals(0, arrival.secondsLeft(500_000))
        assertEquals("a clock that has not moved yet", 125, arrival.secondsLeft(9_000))
        assertEquals(3, minutesUntilBus(125))
        assertEquals(2, minutesUntilBus(120))
        assertEquals(1, minutesUntilBus(31))
        assertNull(minutesUntilBus(30))
        assertNull(minutesUntilBus(0))
    }

    private fun TestScope.tracker(api: TransitLiveApi = this@BusArrivalTrackerTest.api, buses: Flow<LiveBusKey?> = bus) =
        BusArrivalTracker(backgroundScope, api, buses, elapsedRealtime = { currentTime }, jitterMillis = { 0 })

    private fun key(line: String) = LiveBusKey(MapProvider.AMAP, REQUEST.copy(lineName = line))

    private fun leg(provider: MapProvider, details: TransitLegDetails = RIDE): TourLeg =
        NavigationFixtures.ride(details).copy(from = GeoPoint(28.17, 112.94), to = GeoPoint(28.15, 112.93), provider = provider)

    private fun waiting(planProvider: MapProvider, busProvider: MapProvider): NavigationRuntimeState {
        val plan = with(NavigationFixtures) { transitPlan(walk(), leg(busProvider), walk(to = a)) }.copy(mapProvider = planProvider)
        return NavigationFixtures.running(plan, NavigationState.NAVIGATING)
    }

    private companion object {
        const val HALF_A_MINUTE = 30_000L
        const val OBSERVED_AT = "2026-12-28T01:00:00.000Z"
        val RIDE = TransitLegDetails("BUS", line = "156路", direction = "洋湖", departureStop = "天马", arrivalStop = "阳光")
        val REQUEST = TransitLiveRequest(
            lineName = "156路", direction = "洋湖", departureStop = "天马", arrivalStop = "阳光",
            boarding = BackendCoordinate(28.17, 112.94), alighting = BackendCoordinate(28.15, 112.93),
        )
    }
}
