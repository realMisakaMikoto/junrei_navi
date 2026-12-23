package cn.anitabi.navigator.telemetry

import android.content.Context
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

data class TelemetryConsent(
    val analyticsEnabled: Boolean = false,
    val crashlyticsEnabled: Boolean = false,
)

/** The two setters return false when the phone could not keep the answer; the old one stands then. */
interface TelemetryConsentStore {
    fun telemetryConsent(): TelemetryConsent

    fun setAnalyticsConsent(enabled: Boolean): Boolean

    fun setCrashlyticsConsent(enabled: Boolean): Boolean
}

interface TelemetryRuntime {
    fun setAnalyticsCollectionEnabled(enabled: Boolean)

    fun resetAnalyticsData()

    fun setCrashlyticsCollectionEnabled(enabled: Boolean)

    fun deleteUnsentCrashReports()
}

class TelemetryConsentController(
    private val store: TelemetryConsentStore,
    private val runtime: TelemetryRuntime,
) {
    fun currentConsent(): TelemetryConsent = store.telemetryConsent()

    fun applyStoredConsent() {
        val consent = store.telemetryConsent()
        runtime.setAnalyticsCollectionEnabled(consent.analyticsEnabled)
        runtime.setCrashlyticsCollectionEnabled(consent.crashlyticsEnabled)
        if (!consent.crashlyticsEnabled) runtime.deleteUnsentCrashReports()
    }

    /** False when the phone could not keep it: then nothing changes, and the switch shows what goes on. */
    fun setAnalyticsConsent(enabled: Boolean): Boolean {
        if (!store.setAnalyticsConsent(enabled)) return false
        if (enabled) {
            runtime.resetAnalyticsData()
            runtime.setAnalyticsCollectionEnabled(true)
        } else {
            runtime.setAnalyticsCollectionEnabled(false)
            runtime.resetAnalyticsData()
        }
        return true
    }

    /** False as with [setAnalyticsConsent]. */
    fun setCrashlyticsConsent(enabled: Boolean): Boolean {
        if (!store.setCrashlyticsConsent(enabled)) return false
        if (enabled) {
            runtime.deleteUnsentCrashReports()
            runtime.setCrashlyticsCollectionEnabled(true)
        } else {
            runtime.setCrashlyticsCollectionEnabled(false)
            runtime.deleteUnsentCrashReports()
        }
        return true
    }
}

class FirebaseTelemetryRuntime(context: Context) : TelemetryRuntime {
    private val analytics = FirebaseAnalytics.getInstance(context)
    private val crashlytics = FirebaseCrashlytics.getInstance()

    override fun setAnalyticsCollectionEnabled(enabled: Boolean) {
        analytics.setAnalyticsCollectionEnabled(enabled)
    }

    override fun resetAnalyticsData() {
        analytics.resetAnalyticsData()
    }

    override fun setCrashlyticsCollectionEnabled(enabled: Boolean) {
        crashlytics.setCrashlyticsCollectionEnabled(enabled)
    }

    override fun deleteUnsentCrashReports() {
        crashlytics.deleteUnsentReports()
    }
}
