package cn.anitabi.navigator.telemetry

import android.content.Context
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

data class TelemetryConsent(
    val analyticsEnabled: Boolean = false,
    val crashlyticsEnabled: Boolean = false,
)

/** The two setters return false when the phone could not keep the answer. A no counts until the app ends all the same. */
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

    /** False when the phone could not keep it. Nothing starts without a stored yes, but a no stops it at once. */
    fun setAnalyticsConsent(enabled: Boolean): Boolean {
        val isKept = store.setAnalyticsConsent(enabled)
        if (enabled && !isKept) return false
        if (enabled) {
            runtime.resetAnalyticsData()
            runtime.setAnalyticsCollectionEnabled(true)
        } else {
            runtime.setAnalyticsCollectionEnabled(false)
            runtime.resetAnalyticsData()
        }
        return isKept
    }

    /** False as with [setAnalyticsConsent]. */
    fun setCrashlyticsConsent(enabled: Boolean): Boolean {
        val isKept = store.setCrashlyticsConsent(enabled)
        if (enabled && !isKept) return false
        if (enabled) {
            runtime.deleteUnsentCrashReports()
            runtime.setCrashlyticsCollectionEnabled(true)
        } else {
            runtime.setCrashlyticsCollectionEnabled(false)
            runtime.deleteUnsentCrashReports()
        }
        return isKept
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
