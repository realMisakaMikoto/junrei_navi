package cn.anitabi.navigator.navigation.location

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.geo.Gcj02
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationFusion
import cn.anitabi.navigator.core.navigation.LocationOrigin
import com.baidu.location.BDAbstractLocationListener
import com.baidu.location.BDLocation
import com.baidu.location.LocationClient
import com.baidu.location.LocationClientOption
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Supplemental network fixes only. The platform continues to supply satellite fixes. */
internal class BaiduLocationEngine(
    private val context: Context,
    private val onAnswer: (BaiduAnswer) -> Unit = {},
) : LocationEngine {
    private val main = Handler(Looper.getMainLooper())
    private var client: LocationClient? = null
    private var listener: BDAbstractLocationListener? = null
    private var lastTimestamp = 0L
    val isRunning: Boolean get() = client != null
    var lastAnswer: BaiduAnswer? = null
        private set
    var startFailed: Boolean = false
        private set

    override fun start(onSample: (LiveFix) -> Unit): Boolean {
        stop()
        try {
            // The controller has already checked the user's independent location opt-in.
            LocationClient.setAgreePrivacy(true)
            val started = LocationClient(context.applicationContext)
            client = started
            val callback = object : BDAbstractLocationListener() {
                override fun onReceiveLocation(location: BDLocation?) {
                    main.post {
                        if (client === started && location != null) deliver(location, onSample)
                    }
                }
            }
            listener = callback
            started.setLocOption(LocationClientOption().apply {
                setLocationMode(LocationClientOption.LocationMode.Battery_Saving)
                setCoorType(BDLocation.BDLOCATION_COOR_TYPE_GCJ02)
                // Keep the one-second platform stream. The supplementary network service
                // returned flow errors on-device at that rate; four seconds still fits the age limit.
                setFirstLocType(LocationClientOption.FirstLocType.SPEED_IN_FIRST_LOC)
                setScanSpan(NETWORK_INTERVAL_MILLIS)
                setOpenGnss(false)
                setIsNeedAddress(false)
                setIsNeedLocationPoiList(false)
                setIsNeedLocationDescribe(false)
                setEnableCache(false)
                setEnableSystemNetworkFallback(false)
                setEnableSimulateGnss(false)
                setIgnoreKillProcess(true)
            })
            started.registerLocationListener(callback)
            started.start()
            return true
        } catch (_: Exception) {
            // Keep platform positioning if the optional SDK fails to start.
        } catch (_: LinkageError) {
            // The device cannot load a native library.
        }
        stop()
        startFailed = true
        return false
    }

    override fun stop() {
        val stopped = client
        client = null // Invalidate callbacks *before* the asynchronous unbind.
        val callback = listener
        listener = null
        lastAnswer = null
        lastTimestamp = 0L
        startFailed = false
        if (stopped != null) {
            if (callback != null) runCatching { stopped.unRegisterLocationListener(callback) }
            runCatching { stopped.stop() }
        }
    }

    private fun deliver(location: BDLocation, onSample: (LiveFix) -> Unit) {
        val type = location.locType
        val network = type == BDLocation.TypeNetWorkLocation
        val timestamp = if (network) baiduFixTime(location.timeStamp, location.time) else null
        val accuracy = location.radius.toDouble().takeIf { location.hasRadius() && it.isFinite() && it > 0 }
        val repeated = type == BDLocation.TypeCacheLocation || (timestamp != null && timestamp <= lastTimestamp)
        val at = timestamp?.let { baiduSampleElapsed(it, System.currentTimeMillis(), SystemClock.elapsedRealtime()) }
        val point = if (network && !repeated && at != null && accuracy != null) runCatching {
            val reported = GeoPoint(location.latitude, location.longitude)
            when (location.coorType) {
                BDLocation.BDLOCATION_COOR_TYPE_GCJ02 -> Gcj02.toWgs84(reported)
                BDLocation.BDLOCATION_COOR_TYPE_BD09LL -> Bd09.toWgs84(reported)
                BDLocation.BDLOCATION_COOR_TYPE_WGS84 -> reported
                else -> null
            }
        }.getOrNull() else null
        val answer = BaiduAnswer(
            errorCode = if (network || repeated) 0 else type,
            type = type,
            accuracyMeters = accuracy,
            isRepeated = repeated,
            discarded = network && !repeated && point == null,
        )
        lastAnswer = answer
        onAnswer(answer)
        if (point == null || timestamp == null || at == null || accuracy == null) return
        lastTimestamp = timestamp
        onSample(LiveFix(point, accuracy, at, LocationOrigin.BAIDU))
    }

    companion object {
        private const val NETWORK_INTERVAL_MILLIS = 4_000

        fun withdrawConsent() {
            runCatching { LocationClient.setAgreePrivacy(false) }
        }
    }
}

// A mainland network fix can have no numerical timestamp. The SDK then returns the server's
// local wall time, including on phones configured to a different time zone.
private val networkZone = ZoneId.of("Asia/Shanghai")
private val sdkDateTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", java.util.Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

internal fun baiduFixTime(stamp: Long, time: String?): Long? = when {
    stamp in 1_000_000_000L..9_999_999_999L -> stamp * 1000L
    stamp in 1_000_000_000_000L..9_999_999_999_999L -> stamp
    else -> time?.let {
        runCatching { LocalDateTime.parse(it, sdkDateTime).atZone(networkZone).toInstant().toEpochMilli() }.getOrNull()
    }
}

/** Stale network replies must not look new just because their callback ran now. */
internal fun baiduSampleElapsed(timestamp: Long, wallNow: Long, elapsedNow: Long): Long? {
    val age = wallNow - timestamp
    if (age !in 0..LocationFusion.MAX_SAMPLE_AGE_MILLIS || age > elapsedNow) return null
    return elapsedNow - age
}
