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
class BaiduLocationGateTest {
    private val mainland = BaiduGateInput(
        keyConfigured = true,
        hasLocationPermission = true,
        consent = true,
        region = TerritoryRegion.MAINLAND_CHINA,
        networkCountryIso = "cn",
    )

    @Test fun runsInMainlandChinaAfterConsent() {
        assertEquals(BaiduGateDecision.RUN, decideBaiduLocation(mainland))
    }

    @Test fun asksOnceWhenTheUserWasNeverAsked() {
        assertEquals(BaiduGateDecision.ASK, decideBaiduLocation(mainland.copy(consent = null)))
    }

    @Test fun staysOffAfterTheUserSaidNo() {
        assertEquals(BaiduGateDecision.OFF, decideBaiduLocation(mainland.copy(consent = false)))
    }

    @Test fun staysOffWithoutTheKeyOrThePermission() {
        assertEquals(BaiduGateDecision.OFF, decideBaiduLocation(mainland.copy(keyConfigured = false)))
        assertEquals(BaiduGateDecision.OFF, decideBaiduLocation(mainland.copy(hasLocationPermission = false)))
    }

    @Test fun staysOffOutsideMainlandChinaWhateverTheNetworkSays() {
        listOf(TerritoryRegion.JAPAN, TerritoryRegion.HONG_KONG_SAR, TerritoryRegion.MACAO_SAR, TerritoryRegion.CHINA_TAIWAN)
            .forEach { region -> assertEquals(BaiduGateDecision.OFF, decideBaiduLocation(mainland.copy(region = region))) }
    }

    @Test fun theNetworkCountryStandsInUntilThePlaceIsKnown() {
        assertEquals(BaiduGateDecision.RUN, decideBaiduLocation(mainland.copy(region = null, networkCountryIso = "CN")))
        assertEquals(BaiduGateDecision.OFF, decideBaiduLocation(mainland.copy(region = null, networkCountryIso = "jp")))
        assertEquals(BaiduGateDecision.OFF, decideBaiduLocation(mainland.copy(region = null, networkCountryIso = null)))
    }

    private class Store(var answer: Boolean? = null, var hasRoom: Boolean = true) : BaiduLocationConsentStore {
        override fun baiduLocationConsent(): Boolean? = answer
        override fun setBaiduLocationConsent(agreed: Boolean): Boolean {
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
        val baidu = Engine()
        var withdrawn = 0
        val tracker = LiveLocationTracker(listOf(always), baidu, scope.backgroundScope, { scope.testScheduler.currentTime })
        val controller = BaiduLocationController(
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
        assertFalse(fixture.baidu.running)
        fixture.controller.answer(true)
        assertTrue(fixture.baidu.running)
        assertFalse(fixture.controller.consentNeeded.value)
    }

    @Test fun controllerNeverAsksAbroad() = runTest {
        val fixture = Fixture(this, Store(), TerritoryRegion.JAPAN)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(120_000)
        assertFalse(fixture.controller.consentNeeded.value)
        assertFalse(fixture.baidu.running)
    }

    @Test fun takingConsentBackStopsBaiduAtOnce() = runTest {
        val fixture = Fixture(this, Store(answer = true), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        assertTrue(fixture.baidu.running)
        fixture.controller.answer(false)
        assertFalse(fixture.baidu.running)
        assertEquals(1, fixture.withdrawn)
        advanceTimeBy(120_000)
        assertFalse(fixture.baidu.running)
    }

    @Test fun aNoStopsBaiduEvenWhenThePhoneCouldNotKeepIt() = runTest {
        val fixture = Fixture(this, Store(answer = true, hasRoom = false), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        assertFalse("It has to be said that the next start knows nothing of it", fixture.controller.change(false))
        assertEquals(false, fixture.controller.consent())
        assertEquals(1, fixture.withdrawn)
        advanceTimeBy(120_000)
        assertFalse(fixture.baidu.running)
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
        assertFalse(fixture.baidu.running)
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
            assertEquals(agreed, fixture.baidu.running)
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
        assertTrue(fixture.baidu.running)

        store.hasRoom = true
        assertTrue(fixture.controller.change(false))
        advanceTimeBy(120_000)
        assertFalse(fixture.baidu.running)
        assertEquals(false, fixture.controller.consent())
    }

    @Test fun baiduStopsWhenNothingWatchesThePosition() = runTest {
        val fixture = Fixture(this, Store(answer = true), TerritoryRegion.MAINLAND_CHINA)
        fixture.tracker.acquire("map")
        fixture.locate()
        advanceTimeBy(2_001)
        fixture.tracker.release("map")
        advanceTimeBy(LiveLocationTracker.LINGER_MILLIS + 1)
        runCurrent()
        assertFalse(fixture.baidu.running)
    }

    @Test fun networkTimeWithoutAnEpochUsesTheMainlandServerClock() {
        val now = java.time.Instant.parse("2026-12-29T12:04:05Z").toEpochMilli()
        val time = baiduFixTime(-1L, "2026-12-29 20:04:05")
        assertEquals(now, time)
        assertEquals(8_910L, baiduSampleElapsed(requireNotNull(time), now + 1_090L, 10_000L))
        assertEquals(null, baiduSampleElapsed(time, now + 11_856L, 20_000L))
        assertEquals(null, baiduFixTime(0L, "2026-02-30 12:00:00"))
        assertEquals(now, baiduFixTime(now, "2026-12-29 21:04:05"))
    }

    @Test fun sdkTimestampRejectsLateFutureAndMissingSamples() {
        val now = 1_800_000_000_000L
        assertEquals(now, baiduFixTime(now / 1000, null))
        assertEquals(now, baiduFixTime(now, null))
        assertEquals(null, baiduFixTime(0, "unknown"))
        assertEquals(5_000L, baiduSampleElapsed(now - 10_000, now, 15_000))
        assertEquals(null, baiduSampleElapsed(now - 10_001, now, 15_000))
        assertEquals(null, baiduSampleElapsed(now + 1, now, 15_000))
    }
}
