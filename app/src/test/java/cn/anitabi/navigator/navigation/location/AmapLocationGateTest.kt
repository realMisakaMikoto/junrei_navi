package cn.anitabi.navigator.navigation.location

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic regions and positions on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class AmapLocationGateTest {
    private val mainland = AmapGateInput(
        keyConfigured = true,
        hasLocationPermission = true,
        consent = true,
        region = TerritoryRegion.MAINLAND_CHINA,
        networkCountryIso = "cn",
    )

    @Test fun runsInMainlandChinaAfterConsent() {
        assertEquals(AmapGateDecision.RUN, decideAmapLocation(mainland))
    }

    @Test fun asksOnceWhenTheUserWasNeverAsked() {
        assertEquals(AmapGateDecision.ASK, decideAmapLocation(mainland.copy(consent = null)))
    }

    @Test fun staysOffAfterTheUserSaidNo() {
        assertEquals(AmapGateDecision.OFF, decideAmapLocation(mainland.copy(consent = false)))
    }

    @Test fun staysOffWithoutTheKeyOrThePermission() {
        assertEquals(AmapGateDecision.OFF, decideAmapLocation(mainland.copy(keyConfigured = false)))
        assertEquals(AmapGateDecision.OFF, decideAmapLocation(mainland.copy(hasLocationPermission = false)))
    }

    @Test fun staysOffOutsideMainlandChinaWhateverTheNetworkSays() {
        listOf(TerritoryRegion.JAPAN, TerritoryRegion.HONG_KONG_SAR, TerritoryRegion.MACAO_SAR, TerritoryRegion.CHINA_TAIWAN)
            .forEach { region -> assertEquals(AmapGateDecision.OFF, decideAmapLocation(mainland.copy(region = region))) }
    }

    @Test fun theNetworkCountryStandsInUntilThePlaceIsKnown() {
        assertEquals(AmapGateDecision.RUN, decideAmapLocation(mainland.copy(region = null, networkCountryIso = "CN")))
        assertEquals(AmapGateDecision.OFF, decideAmapLocation(mainland.copy(region = null, networkCountryIso = "jp")))
        assertEquals(AmapGateDecision.OFF, decideAmapLocation(mainland.copy(region = null, networkCountryIso = null)))
    }

    private class Store(var answer: Boolean? = null, var hasRoom: Boolean = true) : AmapLocationConsentStore {
        override fun amapLocationConsent(): Boolean? = answer
        override fun setAmapLocationConsent(agreed: Boolean): Boolean {
            if (hasRoom) answer = agreed
            return hasRoom
        }
    }

    private class Engine : LocationEngine {
        var running = false
        var sink: ((LiveFix) -> Unit)? = null
        override fun start(onSample: (LiveFix) -> Unit): Boolean { running = true; sink = onSample; return true }
        override fun stop() { running = false; sink = null }
    }

    private class Fixture(scope: TestScope, store: Store, region: TerritoryRegion?) {
        val always = Engine()
        val amap = Engine()
        var withdrawn = 0
        val tracker = LiveLocationTracker(listOf(always), amap, scope.backgroundScope, { scope.testScheduler.currentTime })
        val controller = AmapLocationController(
            tracker = tracker,
            store = store,
            keyConfigured = true,
            classify = { region },
            networkCountryIso = { null },
            hasLocationPermission = { true },
            onWithdrawn = { withdrawn++ },
            scope = scope.backgroundScope,
            classifyDispatcher = StandardTestDispatcher(scope.testScheduler),
        )

        fun locate() = always.sink?.invoke(LiveFix(GeoPoint(31.0, 121.0), 10.0, 0, LocationOrigin.PLATFORM_GPS))
    }

    @Test fun controllerAsksInMainlandChinaAndStartsOnYes() = runTest {
        val fixture = Fixture(this, Store(), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        assertTrue(fixture.controller.consentNeeded.value)
        assertFalse(fixture.amap.running)
        fixture.controller.answer(true)
        assertTrue(fixture.amap.running)
        assertFalse(fixture.controller.consentNeeded.value)
    }

    @Test fun controllerNeverAsksAbroad() = runTest {
        val fixture = Fixture(this, Store(), TerritoryRegion.JAPAN)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(120_000)
        assertFalse(fixture.controller.consentNeeded.value)
        assertFalse(fixture.amap.running)
    }

    @Test fun takingConsentBackStopsAmapAtOnce() = runTest {
        val fixture = Fixture(this, Store(answer = true), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        assertTrue(fixture.amap.running)
        fixture.controller.answer(false)
        assertFalse(fixture.amap.running)
        assertEquals(1, fixture.withdrawn)
        advanceTimeBy(120_000)
        assertFalse(fixture.amap.running)
    }

    @Test fun aNoStopsAmapEvenWhenThePhoneCouldNotKeepIt() = runTest {
        val fixture = Fixture(this, Store(answer = true, hasRoom = false), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        assertFalse("It has to be said that the next start knows nothing of it", fixture.controller.change(false))
        assertEquals(false, fixture.controller.consent())
        assertEquals(1, fixture.withdrawn)
        advanceTimeBy(120_000)
        assertFalse(fixture.amap.running)
        assertFalse("It is not asked for again either", fixture.controller.consentNeeded.value)
    }

    @Test fun aYesThePhoneCouldNotKeepStartsNothing() = runTest {
        val fixture = Fixture(this, Store(answer = false, hasRoom = false), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        assertFalse(fixture.controller.change(true))
        assertEquals("What goes on is what the switch shows", false, fixture.controller.consent())
        advanceTimeBy(120_000)
        assertFalse(fixture.amap.running)
    }

    @Test fun anAnswerThePhoneCouldNotKeepIsNotAskedForAgainWhileTheAppRuns() = listOf(true, false).forEach { agreed ->
        runTest {
            val fixture = Fixture(this, Store(hasRoom = false), TerritoryRegion.MAINLAND_CHINA)
            fixture.tracker.acquire("map")
            fixture.locate()
            advanceTimeBy(2_001)
            assertTrue(fixture.controller.consentNeeded.value)
            fixture.controller.answer(agreed)
            advanceTimeBy(120_000)
            assertFalse(fixture.controller.consentNeeded.value)
            assertEquals(agreed, fixture.amap.running)
            assertEquals(agreed, fixture.controller.consent())
        }
    }

    @Test fun aSwitchThatWasKeptReplacesAnAnswerThatWasNot() = runTest {
        val store = Store(hasRoom = false)
        val fixture = Fixture(this, store, TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        fixture.controller.answer(true)
        assertTrue(fixture.amap.running)

        store.hasRoom = true
        assertTrue(fixture.controller.change(false))
        advanceTimeBy(120_000)
        assertFalse(fixture.amap.running)
        assertEquals(false, fixture.controller.consent())
    }

    @Test fun amapStopsWhenNothingWatchesThePosition() = runTest {
        val fixture = Fixture(this, Store(answer = true), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        fixture.tracker.release("map")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS + 1)
        runCurrent()
        assertFalse(fixture.amap.running)
    }
}
