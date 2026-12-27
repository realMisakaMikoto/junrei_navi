package cn.anitabi.navigator.navigation.location

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import cn.anitabi.navigator.core.geo.Gcj02
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin
import com.amap.api.location.AMapLocation
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption

/**
 * The AMap location SDK: Wi-Fi and cell positions from AMap's own database, which is what answers
 * quickly indoors in mainland China, where Play services is missing. It sends the position and the
 * Wi-Fi and cell surroundings to AMap, so it only ever starts after the user agreed.
 *
 * AMap answers in GCJ-02 inside China; every sample leaves here as WGS-84 like all the others.
 */
internal class AmapLocationEngine(
    private val context: Context,
    /** Told of every answer, also of those that bring no new position. */
    private val onAnswer: (AmapAnswer) -> Unit = {},
) : LocationEngine {
    private val main = Handler(Looper.getMainLooper())
    private var client: AMapLocationClient? = null

    val isRunning: Boolean get() = client != null

    /** The last answer without its position; null before the first. */
    var lastAnswer: AmapAnswer? = null
        private set

    /** The last [start] could not bring the SDK up at all. */
    var startFailed: Boolean = false
        private set

    override fun start(onSample: (LiveFix) -> Unit): Boolean {
        stop()
        startFailed = !startClient(onSample)
        return !startFailed
    }

    private fun startClient(onSample: (LiveFix) -> Unit): Boolean {
        return try {
            // AMap refuses to build a client before both have been told.
            AMapLocationClient.updatePrivacyShow(context, true, true)
            AMapLocationClient.updatePrivacyAgree(context, true)
            // The app allows no cleartext traffic, and the SDK defaults to it.
            AMapLocationClientOption.setLocationProtocol(AMapLocationClientOption.AMapLocationProtocol.HTTPS)
            val started = AMapLocationClient(context.applicationContext)
            started.setLocationOption(option())
            started.setLocationListener { location -> main.post { if (client === started) deliver(location, onSample) } }
            started.startLocation()
            client = started
            true
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            // The SDK ships no native library for this processor, as on an x86 emulator.
            false
        }
    }

    override fun stop() {
        startFailed = false
        val stopped = client ?: return
        client = null
        lastAnswer = null
        runCatching {
            stopped.stopLocation()
            stopped.onDestroy()
        }
    }

    private fun option() = AMapLocationClientOption()
        .setLocationMode(AMapLocationClientOption.AMapLocationMode.Hight_Accuracy)
        .setInterval(LIVE_LOCATION_INTERVAL_MILLIS)
        .setNeedAddress(false)
        .setLocationCacheEnable(false)
        .setMockEnable(false)

    private fun deliver(location: AMapLocation?, onSample: (LiveFix) -> Unit) {
        location ?: return
        val answer = AmapAnswer(
            errorCode = location.errorCode,
            type = location.locationType,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
            isRepeated = location.locationType in REPEATED_TYPES,
        )
        lastAnswer = answer
        onAnswer(answer)
        if (answer.errorCode != AMapLocation.LOCATION_SUCCESS || answer.isRepeated) return
        val reported = try {
            GeoPoint(location.latitude, location.longitude)
        } catch (_: IllegalArgumentException) {
            return
        }
        onSample(LiveFix(
            coordinate = if (location.coordType == AMapLocation.COORD_TYPE_GCJ02) Gcj02.toWgs84(reported) else reported,
            accuracyMeters = answer.accuracyMeters ?: Double.POSITIVE_INFINITY,
            // AMap stamps network answers with its server's clock, so the arrival is the only time that can be trusted.
            elapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            origin = LocationOrigin.AMAP,
        ))
    }

    companion object {
        /** Answers that repeat an earlier position; taking them as new would hold the dot back. */
        private val REPEATED_TYPES = setOf(
            AMapLocation.LOCATION_TYPE_SAME_REQ,
            AMapLocation.LOCATION_TYPE_FIX_CACHE,
            AMapLocation.LOCATION_TYPE_LAST_LOCATION_CACHE,
        )

        /** Tells the SDK the user took their agreement back; it then refuses to locate at all. */
        fun withdrawConsent(context: Context) {
            try {
                AMapLocationClient.updatePrivacyAgree(context, false)
            } catch (_: Exception) {
                // Nothing was running, so there is nothing to take back.
            } catch (_: LinkageError) {
                // The SDK cannot load on this processor and never located anything.
            }
        }
    }
}
