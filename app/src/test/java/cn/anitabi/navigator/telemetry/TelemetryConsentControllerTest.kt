package cn.anitabi.navigator.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TelemetryConsentControllerTest {
    @Test
    fun `stored opt out is applied and unsent crashes are deleted`() {
        val store = FakeStore()
        val runtime = FakeRuntime()

        TelemetryConsentController(store, runtime).applyStoredConsent()

        assertEquals(
            listOf("analytics:false", "crashlytics:false", "crashlytics:delete"),
            runtime.calls,
        )
    }

    @Test
    fun `analytics consent is persisted and withdrawal clears local analytics`() {
        val store = FakeStore()
        val runtime = FakeRuntime()
        val controller = TelemetryConsentController(store, runtime)

        controller.setAnalyticsConsent(true)
        controller.setAnalyticsConsent(false)

        assertEquals(false, store.consent.analyticsEnabled)
        assertEquals(
            listOf(
                "analytics:reset",
                "analytics:true",
                "analytics:false",
                "analytics:reset",
            ),
            runtime.calls,
        )
    }

    @Test
    fun `crash consent never uploads reports created before consent`() {
        val store = FakeStore()
        val runtime = FakeRuntime()
        val controller = TelemetryConsentController(store, runtime)

        controller.setCrashlyticsConsent(true)
        controller.setCrashlyticsConsent(false)

        assertEquals(false, store.consent.crashlyticsEnabled)
        assertEquals(
            listOf(
                "crashlytics:delete",
                "crashlytics:true",
                "crashlytics:false",
                "crashlytics:delete",
            ),
            runtime.calls,
        )
    }

    @Test
    fun `a yes the phone could not keep starts nothing`() {
        val runtime = FakeRuntime()
        val controller = TelemetryConsentController(FakeStore(hasRoom = false), runtime)

        assertFalse(controller.setAnalyticsConsent(true))
        assertFalse(controller.setCrashlyticsConsent(true))

        assertEquals(TelemetryConsent(), controller.currentConsent())
        assertEquals("What goes on is what the switches show", emptyList<String>(), runtime.calls)
    }

    @Test
    fun `a no stops the collecting even when the phone could not keep it`() {
        val store = FakeStore(TelemetryConsent(analyticsEnabled = true, crashlyticsEnabled = true), hasRoom = false)
        val runtime = FakeRuntime()
        val controller = TelemetryConsentController(store, runtime)

        assertFalse("It has to be said that the next start knows nothing of it", controller.setAnalyticsConsent(false))
        assertFalse(controller.setCrashlyticsConsent(false))

        assertEquals(TelemetryConsent(), controller.currentConsent())
        assertEquals(
            listOf("analytics:false", "analytics:reset", "crashlytics:false", "crashlytics:delete"),
            runtime.calls,
        )
    }

    private class FakeStore(
        var consent: TelemetryConsent = TelemetryConsent(),
        private val hasRoom: Boolean = true,
    ) : TelemetryConsentStore {
        override fun telemetryConsent(): TelemetryConsent = consent

        override fun setAnalyticsConsent(enabled: Boolean): Boolean {
            if (hasRoom || !enabled) consent = consent.copy(analyticsEnabled = enabled)
            return hasRoom
        }

        override fun setCrashlyticsConsent(enabled: Boolean): Boolean {
            if (hasRoom || !enabled) consent = consent.copy(crashlyticsEnabled = enabled)
            return hasRoom
        }
    }

    private class FakeRuntime : TelemetryRuntime {
        val calls = mutableListOf<String>()

        override fun setAnalyticsCollectionEnabled(enabled: Boolean) {
            calls += "analytics:$enabled"
        }

        override fun resetAnalyticsData() {
            calls += "analytics:reset"
        }

        override fun setCrashlyticsCollectionEnabled(enabled: Boolean) {
            calls += "crashlytics:$enabled"
        }

        override fun deleteUnsentCrashReports() {
            calls += "crashlytics:delete"
        }
    }
}
