package cn.anitabi.navigator.telemetry

import android.content.Context
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

internal fun telemetryRuntime(context: Context): TelemetryRuntime = FirebaseTelemetryRuntime(context)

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
