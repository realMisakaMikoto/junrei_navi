package cn.anitabi.navigator.navigation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.FusedFix
import cn.anitabi.navigator.navigation.location.LiveLocationTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

interface CurrentLocationProvider {
    suspend fun currentLocation(): GeoPoint
}

class AndroidLocationProvider(
    private val context: Context,
    private val source: PlatformLocationSource = AndroidPlatformLocationSource(context),
    /** The stream every source feeds; without it only the system providers are asked, once each. */
    private val tracker: LiveLocationTracker? = null,
) : CurrentLocationProvider {
    override suspend fun currentLocation(): GeoPoint = currentLocationFix().coordinate

    /**
     * A qualified fix: the best cached one of the last seconds, else the first good position the
     * live stream gives. Indoors the network, Google or Baidu usually answers before the satellites.
     */
    suspend fun currentLocationFix(
        maxAgeMillis: Long = Long.MAX_VALUE,
        maxAccuracyMeters: Double = Double.MAX_VALUE,
        requireFinePermission: Boolean = false,
    ): QualifiedLocationFix {
        val live = tracker
            ?: return resolveCurrentFix(source, permission(), requireFinePermission, maxAgeMillis, maxAccuracyMeters).toQualifiedFix()
        val kinds = requestableLocationKinds(source, permission(), requireFinePermission)
        bestRecentFix(source, kinds, minOf(maxAgeMillis, RECENT_FIX_MAX_AGE_MILLIS), maxAccuracyMeters)
            ?.let { return it.toQualifiedFix() }
        return liveFix(live, maxAccuracyMeters)?.qualified()
            ?: throw LocationUnavailableException("A recent accurate location is unavailable")
    }

    /**
     * Throws what [currentLocationFix] would throw before it waits for anything.
     *
     * @throws MissingLocationPermissionException without a location permission
     * @throws LocationServicesDisabledException when the system location switch is off
     */
    fun requireLocatable() {
        requestableLocationKinds(source, permission(), requirePrecise = false)
    }

    /** The first position of the stream, or a precise one when that comes within the grace period. */
    private suspend fun liveFix(live: LiveLocationTracker, maxAccuracyMeters: Double): FusedFix? =
        withContext(Dispatchers.Main.immediate) {
            val holder = Any()
            try {
                if (!live.acquire(holder)) return@withContext null
                val qualified: Flow<FusedFix> = live.fixes.filterNotNull().filter { fix ->
                    fix.accuracyMeters <= maxAccuracyMeters &&
                        SystemClock.elapsedRealtime() - fix.elapsedRealtimeMillis <= LIVE_FIX_MAX_AGE_MILLIS
                }
                withTimeoutOrNull(LIVE_FIX_TIMEOUT_MILLIS) {
                    val first = qualified.first()
                    if (first.accuracyMeters <= GOOD_ENOUGH_ACCURACY_METERS) first else {
                        withTimeoutOrNull(BETTER_FIX_GRACE_MILLIS) {
                            qualified.first { it.accuracyMeters <= GOOD_ENOUGH_ACCURACY_METERS }
                        } ?: first
                    }
                }
            } finally {
                live.release(holder)
            }
        }

    private fun FusedFix.qualified() = QualifiedLocationFix(
        coordinate = coordinate,
        accuracyMeters = accuracyMeters,
        capturedAtEpochMillis = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - elapsedRealtimeMillis),
        elapsedRealtimeMillis = elapsedRealtimeMillis,
    )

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
        /** As long as the system itself waits for one current fix. */
        private const val LIVE_FIX_TIMEOUT_MILLIS = 30_000L
        private const val LIVE_FIX_MAX_AGE_MILLIS = 5_000L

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
