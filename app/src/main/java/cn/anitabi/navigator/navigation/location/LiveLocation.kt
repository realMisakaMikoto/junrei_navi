package cn.anitabi.navigator.navigation.location

import android.content.Context
import android.os.SystemClock
import android.telephony.TelephonyManager
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.AndroidPlatformLocationSource
import cn.anitabi.navigator.navigation.BaiduLocationCheck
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
 * Google Play services where the phone has it, and Baidu in mainland China once the user agreed.
 */
internal class LiveLocation(
    context: Context,
    consentStore: BaiduLocationConsentStore,
    classify: (GeoPoint) -> TerritoryRegion?,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val google = GoogleFusedLocationEngine(appContext)
    private val platform = PlatformLocationEngine(appContext, skipFused = { google.isRunning })

    /** How the sources did in the last hours, for the location check. */
    val trace = LocationTrace(File(appContext.noBackupFilesDir, TRACE_FILE), scope)

    /** Null on a build without the Baidu key; such a build never loads the Baidu SDK. */
    val baiduEngine: BaiduLocationEngine? = if (BuildConfig.BAIDU_API_KEY_CONFIGURED) BaiduLocationEngine(appContext, trace::baiduAnswered) else null

    val tracker = LiveLocationTracker(
        // Google first: once it runs, the system's fused provider would only repeat it.
        engines = listOf(google, platform),
        optional = baiduEngine,
        scope = scope,
        elapsedMillis = SystemClock::elapsedRealtime,
        conditions = ::conditions,
        onHeard = trace::heard,
    )

    val baidu = BaiduLocationController(
        tracker = tracker,
        store = consentStore,
        keyConfigured = baiduEngine != null,
        classify = classify,
        networkCountryIso = ::networkCountryIso,
        hasLocationPermission = { AndroidLocationProvider.hasFineLocationPermission(appContext) },
        onWithdrawn = { BaiduLocationEngine.withdrawConsent() },
        scope = scope,
    )

    init {
        scope.launch { tracker.running.collect { isRunning -> if (!isRunning) trace.stoppedListening() } }
    }

    /**
     * What the location check reports about Google and Baidu; it holds no position. The check page
     * is not the map, so locating is held on for as long as Baidu needs to start and answer once.
     */
    suspend fun servicesCheck(): LocationServicesCheck {
        val googleAvailable = GoogleFusedLocationEngine.isAvailable(appContext)
        val engine = baiduEngine ?: return LocationServicesCheck(googleAvailable, BaiduLocationCheck.NoKey)
        when (baidu.consent()) {
            null -> return LocationServicesCheck(googleAvailable, BaiduLocationCheck.NotAsked)
            false -> return LocationServicesCheck(googleAvailable, BaiduLocationCheck.Declined)
            true -> Unit
        }
        if (!AndroidLocationProvider.hasFineLocationPermission(appContext)) {
            return LocationServicesCheck(googleAvailable, BaiduLocationCheck.NeedsPrecise)
        }
        val holder = Any()
        tracker.acquire(holder)
        try {
            withTimeoutOrNull(BAIDU_CHECK_MILLIS) { awaitBaiduAnswer(engine) }
            return LocationServicesCheck(googleAvailable, when {
                engine.startFailed -> BaiduLocationCheck.StartFailed
                !engine.isRunning -> BaiduLocationCheck.Idle
                else -> BaiduLocationCheck.Running(engine.lastAnswer)
            })
        } finally {
            tracker.release(holder)
        }
    }

    /** Returns once Baidu answered or failed to start, or once it is clear that it is not wanted here. */
    private suspend fun awaitBaiduAnswer(engine: BaiduLocationEngine) {
        var waited = 0L
        while (engine.lastAnswer == null && !engine.startFailed) {
            if (waited >= BAIDU_DECISION_MILLIS && baidu.lastDecision != BaiduGateDecision.RUN) return
            delay(BAIDU_CHECK_STEP_MILLIS)
            waited += BAIDU_CHECK_STEP_MILLIS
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

        /** Baidu answers within a few seconds when it answers at all. */
        const val BAIDU_CHECK_MILLIS = 10_000L

        /** By then the place has been looked at at least once, with or without a position. */
        const val BAIDU_DECISION_MILLIS = 3_000L
        const val BAIDU_CHECK_STEP_MILLIS = 250L
    }

    /** The country of the mobile network the phone is on now; needs no permission. */
    private fun networkCountryIso(): String? = runCatching {
        (appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.networkCountryIso
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
