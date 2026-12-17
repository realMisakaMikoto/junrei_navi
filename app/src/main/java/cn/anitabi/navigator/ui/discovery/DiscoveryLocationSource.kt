package cn.anitabi.navigator.ui.discovery

import android.os.SystemClock
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.QualifiedLocationFix

/**
 * A located point for the map, with its accuracy when the platform reported one. [ageMillis] is
 * how old the fix already was when it was read.
 */
data class DiscoveryLocationFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Double? = null,
    val ageMillis: Long = 0,
)

/**
 * Where the discovery map reads the device position. [recentFix] answers from cached fixes at
 * once; [freshFix] may wait for a provider. [lastKnownFix] is what is left when neither answers.
 * All of them throw for a missing permission or a switched-off location service so the map can
 * say which one to fix.
 */
interface DiscoveryLocationSource {
    suspend fun recentFix(): DiscoveryLocationFix?
    suspend fun freshFix(): DiscoveryLocationFix

    /** The last fix the system still holds, ten minutes old at most; never waits for a provider. */
    suspend fun lastKnownFix(): DiscoveryLocationFix? = null

    companion object {
        /** Cached fixes up to two minutes old are good enough to start moving the map. */
        private const val RECENT_MAX_AGE_MILLIS = 120_000L
        private const val FRESH_MAX_AGE_MILLIS = 30_000L
        private const val MAX_ACCURACY_METERS = 5_000.0

        /** A source with no cache, as tests and simple hosts supply. */
        fun fromFresh(fresh: suspend () -> GeoPoint): DiscoveryLocationSource = object : DiscoveryLocationSource {
            override suspend fun recentFix(): DiscoveryLocationFix? = null
            override suspend fun freshFix(): DiscoveryLocationFix = DiscoveryLocationFix(fresh())
        }

        fun from(provider: AndroidLocationProvider): DiscoveryLocationSource = object : DiscoveryLocationSource {
            override suspend fun recentFix(): DiscoveryLocationFix? =
                provider.recentLocationFix(RECENT_MAX_AGE_MILLIS, MAX_ACCURACY_METERS)?.discovery()

            override suspend fun freshFix(): DiscoveryLocationFix =
                provider.currentLocationFix(FRESH_MAX_AGE_MILLIS, MAX_ACCURACY_METERS).discovery()

            override suspend fun lastKnownFix(): DiscoveryLocationFix? =
                provider.recentLocationFix(HELD_LOCATION_MAX_AGE_MILLIS, MAX_ACCURACY_METERS)?.discovery()
        }
    }
}

private fun QualifiedLocationFix.discovery() = DiscoveryLocationFix(coordinate, accuracyMeters, ageMillis())

/** Counted the way the fix was qualified: on the clock that runs while the phone sleeps, when it has one. */
private fun QualifiedLocationFix.ageMillis(): Long {
    val age = if (elapsedRealtimeMillis > 0L) {
        SystemClock.elapsedRealtime() - elapsedRealtimeMillis
    } else {
        System.currentTimeMillis() - capturedAtEpochMillis
    }
    return age.coerceAtLeast(0L)
}

/** Closer for a precise fix, wider when the fix could be anywhere in a district. */
internal fun discoveryLocateZoom(accuracyMeters: Double?): Float = when {
    accuracyMeters == null || accuracyMeters <= 150.0 -> 16f
    accuracyMeters <= 500.0 -> 15f
    accuracyMeters <= 1_500.0 -> 14f
    else -> 13f
}
