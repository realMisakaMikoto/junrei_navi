package cn.anitabi.navigator.navigation.location

import android.location.Location
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin

/** How often every source is asked for a position while something is watching. */
internal const val LIVE_LOCATION_INTERVAL_MILLIS = 1_000L

/** One source of position samples. Main thread only. */
interface LocationEngine {
    /** Starts sending samples to [onSample]; false when this source cannot be listened to now. */
    fun start(onSample: (LiveFix) -> Unit): Boolean

    /** Safe when nothing was started, and never throws. */
    fun stop()
}

private const val NANOS_PER_MILLI = 1_000_000L

/** Null for a position outside the valid coordinate range, which is treated as no position. */
internal fun Location.toLiveFix(origin: LocationOrigin): LiveFix? {
    val coordinate = try {
        GeoPoint(latitude, longitude)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return LiveFix(
        coordinate = coordinate,
        accuracyMeters = if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
        elapsedRealtimeMillis = elapsedRealtimeNanos / NANOS_PER_MILLI,
        origin = origin,
    )
}
