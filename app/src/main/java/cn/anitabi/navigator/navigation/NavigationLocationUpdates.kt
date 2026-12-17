package cn.anitabi.navigator.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import cn.anitabi.navigator.core.model.GeoPoint

/** A fix guidance gets to see. [accuracyMeters] is infinite when the provider did not say. */
internal data class NavigationFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Double,
    val elapsedRealtimeMillis: Long,
)

/**
 * The position updates both navigation services follow: satellites, the network and, where the
 * phone has one, the fused provider. Each is asked for a fix every two seconds, however little the
 * phone moved, and a [LocationFixSelector] picks the ones [onFix] gets. Main thread only.
 */
internal class NavigationLocationUpdates(
    private val context: Context,
    private val onFix: (NavigationFix) -> Unit,
) {
    private var listeners: List<LocationListenerCompat> = emptyList()

    /** The selector of the updates that are running; a fix judged by any other one came too late. */
    private var selector: LocationFixSelector? = null

    /**
     * Starts over with the providers that are switched on now.
     *
     * @throws MissingLocationPermissionException without a location permission
     * @throws LocationUnavailableException when no provider can be listened to
     */
    fun start() {
        stop()
        if (!AndroidLocationProvider.hasLocationPermission(context)) throw MissingLocationPermissionException()
        val manager = manager() ?: throw LocationUnavailableException(NO_PROVIDER_MESSAGE)
        val kinds = AndroidPlatformLocationSource(context)
            .requestable(fine = AndroidLocationProvider.hasFineLocationPermission(context))
        val started = LocationFixSelector()
        selector = started
        listeners = kinds.mapNotNull { kind -> listen(manager, kind, started) }
        if (listeners.isEmpty()) {
            selector = null
            throw LocationUnavailableException(NO_PROVIDER_MESSAGE)
        }
    }

    /**
     * Safe to call when nothing was started, and never throws: it runs while a service cleans up,
     * where nothing can be done about a listener that will not go.
     */
    @SuppressLint("MissingPermission")
    fun stop() {
        val stopped = listeners
        listeners = emptyList()
        selector = null
        val manager = manager() ?: return
        stopped.forEach { listener -> runCatching { LocationManagerCompat.removeUpdates(manager, listener) } }
    }

    private fun manager(): LocationManager? = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    /** Null when the provider went away, or refused, between being listed and being asked. */
    @SuppressLint("MissingPermission")
    private fun listen(
        manager: LocationManager,
        kind: LocationSourceKind,
        judge: LocationFixSelector,
    ): LocationListenerCompat? {
        val listener = LocationListenerCompat { location -> deliver(kind, location, judge) }
        return try {
            LocationManagerCompat.requestLocationUpdates(
                manager, kind.updatesProvider, REQUEST, listener, Looper.getMainLooper(),
            )
            listener
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun deliver(kind: LocationSourceKind, location: Location, judge: LocationFixSelector) {
        if (judge !== selector) return
        // A fix outside the valid coordinate range is treated as no fix.
        val coordinate = try {
            GeoPoint(location.latitude, location.longitude)
        } catch (_: IllegalArgumentException) {
            return
        }
        val accuracyMeters = if (location.hasAccuracy()) location.accuracy.toDouble() else Double.POSITIVE_INFINITY
        if (!judge.accepts(kind, accuracyMeters, SystemClock.elapsedRealtime())) return
        onFix(NavigationFix(coordinate, accuracyMeters, location.elapsedRealtimeNanos / NANOS_PER_MILLI))
    }

    private companion object {
        const val INTERVAL_MILLIS = 2_000L
        const val NANOS_PER_MILLI = 1_000_000L
        const val NO_PROVIDER_MESSAGE = "No location provider is enabled"

        /** Standing still has to count as well, so every fix is wanted, however close to the last. */
        const val MIN_DISTANCE_METERS = 0f

        val REQUEST: LocationRequestCompat = LocationRequestCompat.Builder(INTERVAL_MILLIS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateDistanceMeters(MIN_DISTANCE_METERS)
            .build()
    }
}

/** `LocationManager.FUSED_PROVIDER` is API 31; the string is stable and safe to name earlier. */
private const val FUSED_PROVIDER_NAME = "fused"

/** The provider a kind's updates come from; the same names [AndroidPlatformLocationSource] asks. */
private val LocationSourceKind.updatesProvider: String
    get() = when (this) {
        LocationSourceKind.FUSED -> FUSED_PROVIDER_NAME
        LocationSourceKind.GPS -> LocationManager.GPS_PROVIDER
        LocationSourceKind.NETWORK -> LocationManager.NETWORK_PROVIDER
        LocationSourceKind.PASSIVE -> LocationManager.PASSIVE_PROVIDER
    }
