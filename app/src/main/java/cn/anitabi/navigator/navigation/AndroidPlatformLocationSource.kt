package cn.anitabi.navigator.navigation

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** [PlatformLocationSource] over the system `LocationManager`; no Google Play services needed. */
class AndroidPlatformLocationSource(private val context: Context) : PlatformLocationSource {
    private val manager: LocationManager?
        get() = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    override fun locationEnabled(): Boolean = manager?.let(LocationManagerCompat::isLocationEnabled) == true

    override fun requestable(fine: Boolean): List<LocationSourceKind> {
        val manager = manager ?: return emptyList()
        // GPS needs the precise permission; asking it with only the approximate one throws.
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationSourceKind.FUSED)
            add(LocationSourceKind.NETWORK)
            if (fine) add(LocationSourceKind.GPS)
        }
        return candidates.filter { kind -> manager.usable(kind.providerName) }
    }

    override fun lastKnown(kind: LocationSourceKind): LocationSample? {
        val manager = manager ?: return null
        return try {
            manager.getLastKnownLocation(kind.providerName)?.toSampleOrNull(kind)
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override suspend fun current(kind: LocationSourceKind): LocationSample? {
        val manager = manager ?: return null
        return suspendCancellableCoroutine { continuation ->
            val cancellationSignal = CancellationSignal()
            continuation.invokeOnCancellation { cancellationSignal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager,
                    kind.providerName,
                    cancellationSignal,
                    ContextCompat.getMainExecutor(context),
                ) { location ->
                    if (continuation.isActive) continuation.resume(location?.toSampleOrNull(kind))
                }
            } catch (_: SecurityException) {
                if (continuation.isActive) continuation.resume(null)
            } catch (_: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private fun LocationManager.usable(provider: String): Boolean = try {
        LocationManagerCompat.hasProvider(this, provider) && isProviderEnabled(provider)
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

private val LocationSourceKind.providerName: String
    get() = when (this) {
        LocationSourceKind.FUSED -> FUSED_PROVIDER_NAME
        LocationSourceKind.GPS -> LocationManager.GPS_PROVIDER
        LocationSourceKind.NETWORK -> LocationManager.NETWORK_PROVIDER
        LocationSourceKind.PASSIVE -> LocationManager.PASSIVE_PROVIDER
    }

/** `LocationManager.FUSED_PROVIDER` is API 31; the string is stable and safe to name earlier. */
private const val FUSED_PROVIDER_NAME = "fused"

/** A platform fix outside the valid coordinate range is treated as no fix. */
private fun Location.toSampleOrNull(kind: LocationSourceKind): LocationSample? = try {
    toSample(kind)
} catch (_: IllegalArgumentException) {
    null
}

private fun Location.toSample(kind: LocationSourceKind): LocationSample {
    val elapsedRealtimeMillis = elapsedRealtimeNanos / 1_000_000L
    val ageMillis = if (elapsedRealtimeMillis > 0L) {
        (SystemClock.elapsedRealtime() - elapsedRealtimeMillis).coerceAtLeast(0L)
    } else {
        (System.currentTimeMillis() - time).coerceAtLeast(0L)
    }
    return LocationSample(
        kind = kind,
        coordinate = GeoPoint(latitude, longitude),
        accuracyMeters = if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
        ageMillis = ageMillis,
        capturedAtEpochMillis = time,
        elapsedRealtimeMillis = elapsedRealtimeMillis,
    )
}
