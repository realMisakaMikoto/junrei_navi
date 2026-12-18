package cn.anitabi.navigator.ui.discovery

import android.os.SystemClock
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.FusedFix
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.QualifiedLocationFix
import cn.anitabi.navigator.navigation.location.LiveLocationTracker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow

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

    /**
     * The position as it changes, about once a second while collected, or null for a source that
     * can only be asked. The flow throws like [freshFix] when nothing can be listened to.
     */
    fun fixes(): Flow<DiscoveryLocationFix>? = null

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

        fun from(provider: AndroidLocationProvider, tracker: LiveLocationTracker? = null): DiscoveryLocationSource = object : DiscoveryLocationSource {
            override fun fixes(): Flow<DiscoveryLocationFix>? = tracker?.let { live -> liveFixes(provider, live) }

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

/** Holds [live] while collected and lets go when the collector leaves. */
private fun liveFixes(provider: AndroidLocationProvider, live: LiveLocationTracker): Flow<DiscoveryLocationFix> = flow {
    provider.requireLocatable()
    val holder = Any()
    try {
        if (!live.acquire(holder)) throw LocationUnavailableException("No location provider is enabled")
        var lastShownAt: Long? = null
        live.fixes.filterNotNull().collect { fix ->
            val last = lastShownAt
            val due = last == null || fix.elapsedRealtimeMillis - last >= DISCOVERY_STREAM_INTERVAL_MILLIS
            // The stream may have outlived its sources, as underground; what it still holds then is not now.
            if (due && live.isFresh(fix) && fix.shownOnMap()) {
                lastShownAt = fix.elapsedRealtimeMillis
                emit(DiscoveryLocationFix(fix.coordinate, fix.accuracyMeters))
            }
        }
    } finally {
        live.release(holder)
    }
}

/** The map redraws the own point no more often than this, however many sources report. */
private const val DISCOVERY_STREAM_INTERVAL_MILLIS = 900L
private const val DISCOVERY_MAX_ACCURACY_METERS = 5_000.0

private fun FusedFix.shownOnMap(): Boolean = accuracyMeters <= DISCOVERY_MAX_ACCURACY_METERS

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
