package cn.anitabi.navigator.telemetry

import android.content.Context

/** Neither Firebase startup nor a network permission is present in the isolated sample. */
internal fun telemetryRuntime(@Suppress("UNUSED_PARAMETER") context: Context): TelemetryRuntime = OfflineTelemetry

private object OfflineTelemetry : TelemetryRuntime {
    override fun setAnalyticsCollectionEnabled(enabled: Boolean) = Unit
    override fun resetAnalyticsData() = Unit
    override fun setCrashlyticsCollectionEnabled(enabled: Boolean) = Unit
    override fun deleteUnsentCrashReports() = Unit
}
