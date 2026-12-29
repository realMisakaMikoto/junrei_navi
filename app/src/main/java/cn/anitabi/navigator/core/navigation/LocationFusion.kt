package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** Where a position sample came from. */
enum class LocationOrigin { PLATFORM_GPS, PLATFORM_NETWORK, PLATFORM_FUSED, GOOGLE_FUSED, BAIDU }

/** One position sample from one source, timed on the clock that keeps running while the phone sleeps. */
data class LiveFix(
    val coordinate: GeoPoint,
    /** Horizontal accuracy in metres; positive infinity when the source did not say. */
    val accuracyMeters: Double,
    val elapsedRealtimeMillis: Long,
    val origin: LocationOrigin,
)

/** The position every source agrees on best, and how sure that is. */
data class FusedFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Double,
    val elapsedRealtimeMillis: Long,
    /** The source of the sample that last moved the position. */
    val origin: LocationOrigin,
)

/** What the filter carries from one sample to the next. */
data class FusionState(
    val fix: FusedFix,
    /** How fast the phone moves east and north, in metres per second. */
    val eastMetersPerSecond: Double,
    val northMetersPerSecond: Double,
    /** Uncertainty of the position in square metres, the same along both axes. */
    val positionVariance: Double,
    /** How the errors of position and speed hang together. */
    val crossCovariance: Double,
    /** Uncertainty of the speed, in square metres per square second. */
    val speedVariance: Double,
    /** The most exact sample of the last few seconds; the position claims to be no better. */
    val floor: AccuracyFloor,
    /** Samples turned away in a row; enough of them mean the position itself is what is wrong. */
    val rejectedInARow: Int = 0,
) {
    val speedMetersPerSecond: Double get() = hypot(eastMetersPerSecond, northMetersPerSecond)
}

/**
 * The accuracy of the most exact sample of the last few seconds, and of the best one that came
 * after it. When the first grows too old the second takes its place, so one coarse sample
 * arriving just then does not make a position that satellites still renew look coarse.
 */
data class AccuracyFloor(
    val accuracyMeters: Double,
    val atMillis: Long,
    val nextAccuracyMeters: Double? = null,
    val nextAtMillis: Long = 0L,
) {
    fun after(accuracy: Double, atMillis: Long): AccuracyFloor {
        if (accuracy <= accuracyMeters) return AccuracyFloor(accuracy, atMillis)
        val next = nextAccuracyMeters?.takeIf { atMillis - nextAtMillis <= WINDOW_MILLIS && it < accuracy }
        val nextAt = if (next == null) atMillis else nextAtMillis
        val runnerUp = next ?: accuracy
        return if (atMillis - this.atMillis > WINDOW_MILLIS) AccuracyFloor(runnerUp, nextAt) else copy(nextAccuracyMeters = runnerUp, nextAtMillis = nextAt)
    }

    private companion object {
        const val WINDOW_MILLIS = 3_000L
    }
}

/**
 * Follows the phone with a position and a speed, so the position keeps up with someone walking or
 * riding instead of trailing behind them. Samples of several sources are weighed by how exact each
 * claims to be: a five-metre satellite fix outweighs a thirty-metre network fix without either
 * being switched off. A coarse sample far from a position that is still being renewed is turned
 * away; three in a row take over, which is what happens within seconds of the satellites going quiet.
 *
 * The speed a source reports is not used: some report zero while the phone moves.
 */
object LocationFusion {
    /** A sample older than this says where the phone was, not where it is. */
    const val MAX_SAMPLE_AGE_MILLIS = 10_000L

    /** Faster than any train a pilgrim rides; a sample implying more says nothing about the speed. */
    const val MAX_SPEED_METERS_PER_SECOND = 120.0

    /**
     * How hard the phone may speed up, slow down or turn unseen: about 1.2 m/s² each second. More
     * follows a turn sooner and smooths a standing phone less.
     */
    private const val ACCELERATION_NOISE = 1.5

    /** Before two samples the speed is anyone's guess, up to that of a car in town. */
    private const val UNKNOWN_SPEED_VARIANCE = 100.0
    private const val MIN_ACCURACY_METERS = 3.0
    private const val UNKNOWN_ACCURACY_METERS = 100.0
    private const val GATE_SIGMAS_SQUARED = 9.0
    private const val COARSER_FACTOR = 1.5
    private const val REJECTS_BEFORE_TAKEOVER = 3
    private const val METERS_PER_DEGREE = 111_320.0
    private const val MIN_SPEED_INTERVAL_SECONDS = 0.2

    /** The state after [sample]; the same [state] back when the sample was turned away or too old. */
    fun fuse(state: FusionState?, sample: LiveFix, nowElapsedMillis: Long): FusionState? {
        if (nowElapsedMillis - sample.elapsedRealtimeMillis > MAX_SAMPLE_AGE_MILLIS) return state
        val accuracy = sample.usableAccuracyMeters() ?: return state
        if (state == null) return startedAt(sample, accuracy, east = 0.0, north = 0.0)
        val ahead = state.aheadTo(sample)
        val noise = accuracy * accuracy
        val surprising = ahead.missEast * ahead.missEast + ahead.missNorth * ahead.missNorth >
            GATE_SIGMAS_SQUARED * (ahead.positionVariance + noise)
        val coarser = accuracy > sqrt(ahead.positionVariance) * COARSER_FACTOR
        val tooFast = ahead.distance / max(ahead.seconds, 1.0) > MAX_SPEED_METERS_PER_SECOND
        if (coarser && (surprising || tooFast) && state.rejectedInARow < REJECTS_BEFORE_TAKEOVER - 1) {
            return state.copy(rejectedInARow = state.rejectedInARow + 1)
        }
        // A sample this far off that is still believed means the position was wrong, not the sample.
        if (surprising || tooFast) return state.restartedAt(sample, accuracy, ahead)
        return state.corrected(sample, accuracy, ahead)
    }

    /** Where the phone should be by the time of a sample, and how far the sample is from there. */
    private class Ahead(
        val seconds: Double,
        val eastOffset: Double,
        val northOffset: Double,
        val missEast: Double,
        val missNorth: Double,
        val positionVariance: Double,
        val crossCovariance: Double,
        val speedVariance: Double,
    ) {
        val distance: Double get() = hypot(eastOffset, northOffset)
    }

    private fun FusionState.aheadTo(sample: LiveFix): Ahead {
        // A slower source may report a moment the position is already past. Its sample is compared
        // with where the phone was then, so it does not pull a moving phone back.
        val sinceFix = (sample.elapsedRealtimeMillis - fix.elapsedRealtimeMillis) / 1_000.0
        val seconds = max(0.0, sinceFix)
        val offset = offsetMeters(fix.coordinate, sample.coordinate)
        return Ahead(
            seconds = seconds,
            eastOffset = offset.first,
            northOffset = offset.second,
            missEast = offset.first - eastMetersPerSecond * sinceFix,
            missNorth = offset.second - northMetersPerSecond * sinceFix,
            positionVariance = positionVariance + 2 * seconds * crossCovariance + seconds * seconds * speedVariance +
                ACCELERATION_NOISE * seconds * seconds * seconds / 3,
            crossCovariance = crossCovariance + seconds * speedVariance + ACCELERATION_NOISE * seconds * seconds / 2,
            speedVariance = speedVariance + ACCELERATION_NOISE * seconds,
        )
    }

    private fun FusionState.corrected(sample: LiveFix, accuracy: Double, ahead: Ahead): FusionState {
        val innovation = ahead.positionVariance + accuracy * accuracy
        val positionGain = ahead.positionVariance / innovation
        val speedGain = ahead.crossCovariance / innovation
        val east = eastMetersPerSecond + speedGain * ahead.missEast
        val north = northMetersPerSecond + speedGain * ahead.missNorth
        // A speed no train reaches came from a bad sample; it is cut back, its direction kept.
        val excess = max(1.0, hypot(east, north) / MAX_SPEED_METERS_PER_SECOND)
        val remaining = (1 - positionGain) * ahead.positionVariance
        // Samples from one source repeat each other, so they never make the position surer than the best of them.
        val floor = floor.after(accuracy, sample.elapsedRealtimeMillis)
        return FusionState(
            fix = FusedFix(
                coordinate = moved(
                    fix.coordinate,
                    eastMetersPerSecond * ahead.seconds + positionGain * ahead.missEast,
                    northMetersPerSecond * ahead.seconds + positionGain * ahead.missNorth,
                ),
                accuracyMeters = max(sqrt(remaining), floor.accuracyMeters),
                elapsedRealtimeMillis = max(sample.elapsedRealtimeMillis, fix.elapsedRealtimeMillis),
                origin = if (positionGain >= 0.5) sample.origin else fix.origin,
            ),
            eastMetersPerSecond = east / excess,
            northMetersPerSecond = north / excess,
            positionVariance = remaining,
            crossCovariance = (1 - positionGain) * ahead.crossCovariance,
            speedVariance = ahead.speedVariance - speedGain * ahead.crossCovariance,
            floor = floor,
        )
    }

    /**
     * The phone is where [sample] says. The way there gives the speed when it is one a phone can
     * travel at; after a leap it says nothing, and the speed is unknown again.
     */
    private fun FusionState.restartedAt(sample: LiveFix, accuracy: Double, ahead: Ahead): FusionState {
        val travelled = ahead.seconds >= MIN_SPEED_INTERVAL_SECONDS &&
            ahead.distance / ahead.seconds <= MAX_SPEED_METERS_PER_SECOND
        return startedAt(
            sample = sample,
            accuracy = accuracy,
            east = if (travelled) ahead.eastOffset / ahead.seconds else 0.0,
            north = if (travelled) ahead.northOffset / ahead.seconds else 0.0,
        ).let { started ->
            started.copy(fix = started.fix.copy(
                elapsedRealtimeMillis = max(sample.elapsedRealtimeMillis, fix.elapsedRealtimeMillis),
            ))
        }
    }

    private fun startedAt(sample: LiveFix, accuracy: Double, east: Double, north: Double) = FusionState(
        fix = FusedFix(sample.coordinate, accuracy, sample.elapsedRealtimeMillis, sample.origin),
        eastMetersPerSecond = east,
        northMetersPerSecond = north,
        positionVariance = accuracy * accuracy,
        crossCovariance = 0.0,
        speedVariance = UNKNOWN_SPEED_VARIANCE,
        floor = AccuracyFloor(accuracy, sample.elapsedRealtimeMillis),
    )

    private fun LiveFix.usableAccuracyMeters(): Double? = when {
        accuracyMeters.isNaN() || accuracyMeters < 0 -> null
        accuracyMeters.isInfinite() -> UNKNOWN_ACCURACY_METERS
        else -> accuracyMeters.coerceAtLeast(MIN_ACCURACY_METERS)
    }

    /** East and north of [from], in metres; exact enough over the few hundred metres it is used for. */
    internal fun offsetMeters(from: GeoPoint, to: GeoPoint): Pair<Double, Double> {
        val dLon = from.longitudeTo(to)
        val east = dLon * METERS_PER_DEGREE * cos(Math.toRadians(from.latitude))
        val north = (to.latitude - from.latitude) * METERS_PER_DEGREE
        return east to north
    }

    internal fun moved(from: GeoPoint, eastMeters: Double, northMeters: Double): GeoPoint {
        val latitude = (from.latitude + northMeters / METERS_PER_DEGREE).coerceIn(-90.0, 90.0)
        val scale = METERS_PER_DEGREE * cos(Math.toRadians(from.latitude))
        val longitude = if (scale < 1.0) from.longitude else from.longitude + eastMeters / scale
        return GeoPoint(latitude, longitude.wrappedLongitude())
    }
}

/**
 * Measure from the date line on each side so that +180 and -180 give exactly the same
 * distance, even for a very short street.
 */
internal fun GeoPoint.longitudeTo(point: GeoPoint): Double {
    val delta = point.longitude - longitude
    return when {
        delta > 180 -> (point.longitude - 180) - (longitude + 180)
        delta < -180 -> (point.longitude + 180) - (longitude - 180)
        else -> delta
    }
}

/** A longitude on either side of the date line. */
internal fun Double.wrappedLongitude(): Double = when {
    this > 180 -> this - 360
    this < -180 -> this + 360
    else -> this
}
