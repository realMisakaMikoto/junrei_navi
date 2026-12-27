package cn.anitabi.navigator.navigation.location

import android.content.Context
import android.os.SystemClock
import android.telephony.TelephonyManager
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.AndroidPlatformLocationSource
import cn.anitabi.navigator.navigation.AmapLocationCheck
import cn.anitabi.navigator.navigation.LocationServicesCheck
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Everything that locates the phone continuously, built once for the app: the system providers,
 * Google Play services where the phone has it, and AMap in mainland China once the user agreed.
 */
internal class LiveLocation(
    context: Context,
    consentStore: AmapLocationConsentStore,
    classify: (GeoPoint) -> TerritoryRegion?,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val google = GoogleFusedLocationEngine(appContext)
    private val platform = PlatformLocationEngine(appContext, skipFused = { google.isRunning })

    /** How the sources did in the last hours, for the location check. */
    val trace = LocationTrace(File(appContext.noBackupFilesDir, TRACE_FILE), scope)

    /** Null on a build without the AMap key; such a build never loads the AMap SDK. */
    val amapEngine: AmapLocationEngine? = if (BuildConfig.AMAP_API_KEY_CONFIGURED) AmapLocationEngine(appContext, trace::amapAnswered) else null

    val tracker = LiveLocationTracker(
        // Google first: once it runs, the system's fused provider would only repeat it.
        engines = listOf(google, platform),
        optional = amapEngine,
        scope = scope,
        elapsedMillis = SystemClock::elapsedRealtime,
        conditions = ::conditions,
        onHeard = trace::heard,
    )

    val amap = AmapLocationController(
        tracker = tracker,
        store = consentStore,
        keyConfigured = amapEngine != null,
        classify = classify,
        networkCountryIso = ::networkCountryIso,
        hasLocationPermission = { AndroidLocationProvider.hasLocationPermission(appContext) },
        onWithdrawn = { AmapLocationEngine.withdrawConsent(appContext) },
        scope = scope,
    )

    init {
        scope.launch { tracker.running.collect { isRunning -> if (!isRunning) trace.stoppedListening() } }
    }

    /**
     * What the location check reports about Google and AMap; it holds no position. The check page
     * is not the map, so locating is held on for as long as AMap needs to start and answer once.
     */
    suspend fun servicesCheck(): LocationServicesCheck {
        val googleAvailable = GoogleFusedLocationEngine.isAvailable(appContext)
        val engine = amapEngine ?: return LocationServicesCheck(googleAvailable, AmapLocationCheck.NoKey)
        when (amap.consent()) {
            null -> return LocationServicesCheck(googleAvailable, AmapLocationCheck.NotAsked)
            false -> return LocationServicesCheck(googleAvailable, AmapLocationCheck.Declined)
            true -> Unit
        }
        val holder = Any()
        tracker.acquire(holder)
        try {
            withTimeoutOrNull(AMAP_CHECK_MILLIS) { awaitAmapAnswer(engine) }
            return LocationServicesCheck(googleAvailable, when {
                engine.startFailed -> AmapLocationCheck.StartFailed
                !engine.isRunning -> AmapLocationCheck.Idle
                else -> AmapLocationCheck.Running(engine.lastAnswer)
            })
        } finally {
            tracker.release(holder)
        }
    }

    /** Returns once AMap answered or failed to start, or once it is clear that it is not wanted here. */
    private suspend fun awaitAmapAnswer(engine: AmapLocationEngine) {
        var waited = 0L
        while (engine.lastAnswer == null && !engine.startFailed) {
            if (waited >= AMAP_DECISION_MILLIS && amap.lastDecision != AmapGateDecision.RUN) return
            delay(AMAP_CHECK_STEP_MILLIS)
            waited += AMAP_CHECK_STEP_MILLIS
        }
    }

    /** A permission granted or a provider switched on since the engines started calls for a restart. */
    private fun conditions(): Any {
        val precise = AndroidLocationProvider.hasFineLocationPermission(appContext)
        return listOf(
            AndroidLocationProvider.hasLocationPermission(appContext),
            precise,
            AndroidPlatformLocationSource(appContext).requestable(fine = precise),
        )
    }

    private companion object {
        const val TRACE_FILE = "location_trace.json"

        /** AMap answers within a few seconds when it answers at all. */
        const val AMAP_CHECK_MILLIS = 10_000L

        /** By then the place has been looked at at least once, with or without a position. */
        const val AMAP_DECISION_MILLIS = 3_000L
        const val AMAP_CHECK_STEP_MILLIS = 250L
    }

    /** The country of the mobile network the phone is on now; needs no permission. */
    private fun networkCountryIso(): String? = runCatching {
        (appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.networkCountryIso
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
