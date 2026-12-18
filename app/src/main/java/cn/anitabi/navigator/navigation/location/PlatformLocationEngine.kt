package cn.anitabi.navigator.navigation.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.os.Looper
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.AndroidPlatformLocationSource
import cn.anitabi.navigator.navigation.LocationSourceKind

/**
 * Satellites, the network and, where the phone has one, the fused provider of the system. Each is
 * asked for a position every second, however little the phone moved. [skipFused] leaves the fused
 * provider out when Google Play services already sends the same positions.
 */
internal class PlatformLocationEngine(
    private val context: Context,
    private val skipFused: () -> Boolean = { false },
) : LocationEngine {
    private var listeners: List<LocationListenerCompat> = emptyList()

    override fun start(onSample: (LiveFix) -> Unit): Boolean {
        stop()
        val manager = manager() ?: return false
        val kinds = AndroidPlatformLocationSource(context)
            .requestable(fine = AndroidLocationProvider.hasFineLocationPermission(context))
            .filterNot { it == LocationSourceKind.FUSED && skipFused() }
        listeners = kinds.mapNotNull { kind -> listen(manager, kind, onSample) }
        return listeners.isNotEmpty()
    }

    @SuppressLint("MissingPermission")
    override fun stop() {
        val stopped = listeners
        listeners = emptyList()
        val manager = manager() ?: return
        stopped.forEach { listener -> runCatching { LocationManagerCompat.removeUpdates(manager, listener) } }
    }

    private fun manager(): LocationManager? = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    /** Null when the provider went away, or refused, between being listed and being asked. */
    @SuppressLint("MissingPermission")
    private fun listen(
        manager: LocationManager,
        kind: LocationSourceKind,
        onSample: (LiveFix) -> Unit,
    ): LocationListenerCompat? {
        val origin = kind.origin ?: return null
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: android.location.Location) {
                if (this in listeners) location.toLiveFix(origin)?.let(onSample)
            }
        }
        return try {
            LocationManagerCompat.requestLocationUpdates(manager, kind.providerName, REQUEST, listener, Looper.getMainLooper())
            listener
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        /** Standing still has to count as well, so every fix is wanted, however close to the last. */
        const val MIN_DISTANCE_METERS = 0f

        val REQUEST: LocationRequestCompat = LocationRequestCompat.Builder(LIVE_LOCATION_INTERVAL_MILLIS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateDistanceMeters(MIN_DISTANCE_METERS)
            .build()
    }
}

/** `LocationManager.FUSED_PROVIDER` is API 31; the string is stable and safe to name earlier. */
private const val FUSED_PROVIDER_NAME = "fused"

private val LocationSourceKind.providerName: String
    get() = when (this) {
        LocationSourceKind.FUSED -> FUSED_PROVIDER_NAME
        LocationSourceKind.GPS -> LocationManager.GPS_PROVIDER
        LocationSourceKind.NETWORK -> LocationManager.NETWORK_PROVIDER
        LocationSourceKind.PASSIVE -> LocationManager.PASSIVE_PROVIDER
    }

/** The passive provider only repeats what others found, so it sends nothing of its own. */
private val LocationSourceKind.origin: LocationOrigin?
    get() = when (this) {
        LocationSourceKind.FUSED -> LocationOrigin.PLATFORM_FUSED
        LocationSourceKind.GPS -> LocationOrigin.PLATFORM_GPS
        LocationSourceKind.NETWORK -> LocationOrigin.PLATFORM_NETWORK
        LocationSourceKind.PASSIVE -> null
    }
