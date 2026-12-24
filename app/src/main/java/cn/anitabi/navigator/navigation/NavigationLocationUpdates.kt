package cn.anitabi.navigator.navigation

import android.content.Context
import android.os.SystemClock
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.navigation.location.LiveLocationTracker
import cn.anitabi.navigator.navigation.location.PlatformLocationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** A fix guidance gets to see. [accuracyMeters] is infinite when the provider did not say. */
internal data class NavigationFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Double,
    val elapsedRealtimeMillis: Long,
)

/**
 * The position updates both navigation services follow. They come from the stream the whole app
 * shares, where every source is asked each second and their samples are fused, so guidance and
 * the map never disagree about where the phone is. Main thread only.
 */
internal class NavigationLocationUpdates(
    private val context: Context,
    private val onFix: (NavigationFix) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tracker: LiveLocationTracker by lazy {
        (context.applicationContext as? AnitabiApplication)?.container?.liveLocation?.tracker ?: ownTracker()
    }
    private var following: Job? = null

    /** Whether the sources were asked with the permission for the exact position. */
    private var isExact = false

    /**
     * Starts over with the sources that can be listened to now.
     *
     * @throws MissingLocationPermissionException without a location permission
     * @throws LocationServicesDisabledException when the system's location is switched off
     * @throws LocationUnavailableException when no source can be listened to
     */
    fun start() {
        stop()
        // Google's provider accepts a request with the system's location switched off and then stays
        // silent, so the switch is looked at here; guidance must not start without saying why it is blind.
        AndroidLocationProvider(context).requireLocatable()
        isExact = AndroidLocationProvider.hasFineLocationPermission(context)
        if (!tracker.acquire(this)) {
            tracker.release(this)
            throw LocationUnavailableException(NO_PROVIDER_MESSAGE)
        }
        following = scope.launch {
            var lastAtMillis: Long? = null
            tracker.fixes.filterNotNull().collect { fix ->
                // Several sources together report a few times a second; guidance, its notification and
                // its voice need one position a second, and never one left over from before a tunnel.
                val due = lastAtMillis?.let { fix.elapsedRealtimeMillis - it >= MIN_FIX_INTERVAL_MILLIS } ?: true
                if (due && tracker.isFresh(fix)) {
                    lastAtMillis = fix.elapsedRealtimeMillis
                    onFix(NavigationFix(fix.coordinate, fix.accuracyMeters, fix.elapsedRealtimeMillis))
                }
            }
        }
    }

    /**
     * Takes in that the user has allowed the exact position since [start]. Sources go on giving a rough
     * one to whoever was allowed no more when they were asked, and the satellites are not asked at all then.
     */
    fun takeUpExactLocation() {
        if (following == null || isExact || !AndroidLocationProvider.hasFineLocationPermission(context)) return
        isExact = tracker.acquire(this)
    }

    /**
     * Safe to call when nothing was started, and never throws: it runs while a service cleans up,
     * where nothing can be done about a listener that will not go.
     */
    fun stop() {
        following?.cancel()
        following = null
        runCatching { tracker.release(this) }
    }

    /** A host without the app's container, as some tests are, still gets the system providers. */
    private fun ownTracker() = LiveLocationTracker(
        engines = listOf(PlatformLocationEngine(context.applicationContext)),
        optional = null,
        scope = scope,
        elapsedMillis = SystemClock::elapsedRealtime,
    )

    private companion object {
        const val NO_PROVIDER_MESSAGE = "No location provider is enabled"
        const val MIN_FIX_INTERVAL_MILLIS = 900L
    }
}
