package cn.anitabi.navigator.navigation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import cn.anitabi.navigator.core.model.GeoPoint

interface CurrentLocationProvider {
    suspend fun currentLocation(): GeoPoint
}

class AndroidLocationProvider(
    private val context: Context,
    private val source: PlatformLocationSource = AndroidPlatformLocationSource(context),
) : CurrentLocationProvider {
    override suspend fun currentLocation(): GeoPoint = currentLocationFix().coordinate

    /**
     * A qualified fix: the best recent cached one, else a race between every provider the
     * permission allows. Indoors the network or fused provider usually answers first.
     */
    suspend fun currentLocationFix(
        maxAgeMillis: Long = Long.MAX_VALUE,
        maxAccuracyMeters: Double = Double.MAX_VALUE,
        requireFinePermission: Boolean = false,
    ): QualifiedLocationFix =
        resolveCurrentFix(source, permission(), requireFinePermission, maxAgeMillis, maxAccuracyMeters).toQualifiedFix()

    /** Only a cached fix, or `null`; never waits for a provider. */
    fun recentLocationFix(maxAgeMillis: Long, maxAccuracyMeters: Double): QualifiedLocationFix? =
        resolveRecentFix(source, permission(), maxAgeMillis, maxAccuracyMeters)?.toQualifiedFix()

    /** Asks every provider once and reports what each said; the report holds no coordinate. */
    internal suspend fun checkLocation(): LocationCheckReport = runLocationCheck(
        source = source,
        permission = permission(),
        device = LocationCheckDevice(Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.MODEL),
        elapsedMillis = SystemClock::elapsedRealtime,
    )

    private fun permission() = LocationPermissionState(
        approximate = hasLocationPermission(context),
        precise = hasFineLocationPermission(context),
    )

    companion object {
        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun hasFineLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}

data class QualifiedLocationFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Double,
    val capturedAtEpochMillis: Long,
    val elapsedRealtimeMillis: Long,
)

internal fun isQualifiedLocationFix(
    ageMillis: Long,
    accuracyMeters: Double,
    maxAgeMillis: Long,
    maxAccuracyMeters: Double,
): Boolean = ageMillis in 0..maxAgeMillis &&
    accuracyMeters.isFinite() &&
    accuracyMeters in 0.0..maxAccuracyMeters

class MissingLocationPermissionException : Exception("Location permission is required")
open class LocationUnavailableException(message: String) : Exception(message)

/** The system location switch is off; still a [LocationUnavailableException] for older callers. */
class LocationServicesDisabledException : LocationUnavailableException("Location services are turned off")
