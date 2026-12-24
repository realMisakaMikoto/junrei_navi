package cn.anitabi.navigator.core.navigation

/** What a fix is exact enough for. */
enum class LocationFixQuality {
    /** Exact enough for everything: arrivals, turns, leaving the route and announced distances. */
    PRECISE,

    /** Only tells which station the user is at. It may be shown, as an approximate position. */
    STATION,

    /** Too coarse to act on or to show. */
    UNUSABLE,
}

/** A fix at most this uncertain is taken at its word; the map-app engine draws the same line. */
const val PRECISE_FIX_ACCURACY_METERS = ExternalMapEngine.MAX_FIX_ACCURACY_METERS

/** A fix at most this uncertain still tells one station from the next. */
const val STATION_FIX_ACCURACY_METERS = NavigationEngine.STATION_RADIUS_METERS

/** After this long without a fix that at least tells the station, the shown position counts as old. */
const val LOCATION_STALE_AFTER_MILLIS = 30_000L

/** An unknown accuracy (infinite, or not a number) is no better than a coarse one. */
fun locationFixQuality(accuracyMeters: Double): LocationFixQuality = when {
    !(accuracyMeters >= 0.0) -> LocationFixQuality.UNUSABLE
    accuracyMeters <= PRECISE_FIX_ACCURACY_METERS -> LocationFixQuality.PRECISE
    accuracyMeters <= STATION_FIX_ACCURACY_METERS -> LocationFixQuality.STATION
    else -> LocationFixQuality.UNUSABLE
}

/**
 * Remembers when the user's position was last known well enough to place them. It is kept in
 * memory only and never saved: whoever holds a new one starts counting at the first time it hears.
 * Any clock will do, as long as every call uses the same one.
 */
class LocationFreshness {
    private var knownAtMillis: Long? = null
    private var latestMillis: Long? = null

    /** Time went by. The first call is where the count starts. */
    fun onTime(nowMillis: Long) {
        if (knownAtMillis == null) knownAtMillis = nowMillis
        latestMillis = nowMillis
    }

    /** A fix arrived that at least tells the station. */
    fun onUsableFix(nowMillis: Long) {
        knownAtMillis = nowMillis
        latestMillis = nowMillis
    }

    /** How long ago the last usable fix came, or the count started when none has come yet. */
    val unknownForMillis: Long
        get() {
            val knownAt = knownAtMillis ?: return 0L
            val latest = latestMillis ?: return 0L
            return latest - knownAt
        }

    /** True once no usable fix has come for more than [LOCATION_STALE_AFTER_MILLIS]. */
    val isStale: Boolean get() = unknownForMillis > LOCATION_STALE_AFTER_MILLIS
}
