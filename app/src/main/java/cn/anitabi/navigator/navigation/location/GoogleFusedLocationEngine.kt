package cn.anitabi.navigator.navigation.location

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * The fused location of Google Play services: satellites, Wi-Fi, cell towers and the motion
 * sensors together. It is only there on phones with Play services; everywhere else [start] says no.
 */
internal class GoogleFusedLocationEngine(private val context: Context) : LocationEngine {
    private var callback: LocationCallback? = null

    val isRunning: Boolean get() = callback != null

    @SuppressLint("MissingPermission")
    override fun start(onSample: (LiveFix) -> Unit): Boolean {
        stop()
        if (!isAvailable(context)) return false
        val started = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (callback !== this) return
                result.locations.forEach { location -> location.toLiveFix(LocationOrigin.GOOGLE_FUSED)?.let(onSample) }
            }
        }
        return try {
            LocationServices.getFusedLocationProviderClient(context)
                .requestLocationUpdates(request(), started, Looper.getMainLooper())
            callback = started
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
    }

    override fun stop() {
        val stopped = callback ?: return
        callback = null
        runCatching { LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(stopped) }
    }

    /** Without the precise permission Play services refuses the high-accuracy priority outright. */
    private fun request(): LocationRequest {
        val precise = AndroidLocationProvider.hasFineLocationPermission(context)
        val priority = if (precise) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        return LocationRequest.Builder(priority, LIVE_LOCATION_INTERVAL_MILLIS)
            .setMinUpdateIntervalMillis(MIN_INTERVAL_MILLIS)
            .setMinUpdateDistanceMeters(0f)
            .setWaitForAccurateLocation(false)
            .build()
    }

    companion object {
        private const val MIN_INTERVAL_MILLIS = 500L

        /** Whether this phone has a Play services that can be asked at all. */
        fun isAvailable(context: Context): Boolean = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
    }
}
