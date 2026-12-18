package cn.anitabi.navigator.navigation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How far someone may have walked or ridden since an older fix, used only to rank fixes. */
private const val STALE_DRIFT_METERS_PER_SECOND = 1.5

/**
 * Cached fixes up to this age answer at once; older ones make way for a fresh request. A minute
 * used to pass for recent, which put the start of a route where the user had been, not where they are.
 */
internal const val RECENT_FIX_MAX_AGE_MILLIS = 10_000L

/** A current fix this good ends the race at once; a coarser one waits briefly for a better one. */
internal const val GOOD_ENOUGH_ACCURACY_METERS = 50.0
internal const val BETTER_FIX_GRACE_MILLIS = 2_000L

/** What the user granted; [approximate] is true whenever either location permission is held. */
internal data class LocationPermissionState(val approximate: Boolean, val precise: Boolean)

/**
 * The providers worth asking, or why none may be asked. GPS is only offered with the precise
 * permission, so an approximate-only grant never surfaces as a permission failure.
 */
internal fun requestableLocationKinds(
    source: PlatformLocationSource,
    permission: LocationPermissionState,
    requirePrecise: Boolean,
): List<LocationSourceKind> {
    if (requirePrecise && !permission.precise) throw MissingLocationPermissionException()
    if (!permission.approximate && !permission.precise) throw MissingLocationPermissionException()
    if (!source.locationEnabled()) throw LocationServicesDisabledException()
    return source.requestable(fine = permission.precise)
}

/** The best recent cached fix, else a race between every provider the permission allows. */
internal suspend fun resolveCurrentFix(
    source: PlatformLocationSource,
    permission: LocationPermissionState,
    requirePrecise: Boolean,
    maxAgeMillis: Long,
    maxAccuracyMeters: Double,
): LocationSample {
    val kinds = requestableLocationKinds(source, permission, requirePrecise)
    val recentMaxAge = minOf(maxAgeMillis, RECENT_FIX_MAX_AGE_MILLIS)
    return bestRecentFix(source, kinds, recentMaxAge, maxAccuracyMeters)
        ?: raceCurrentFix(source, kinds, maxAgeMillis, maxAccuracyMeters)
        ?: throw LocationUnavailableException("A recent accurate location is unavailable")
}

internal fun resolveRecentFix(
    source: PlatformLocationSource,
    permission: LocationPermissionState,
    maxAgeMillis: Long,
    maxAccuracyMeters: Double,
): LocationSample? = bestRecentFix(
    source, requestableLocationKinds(source, permission, requirePrecise = false), maxAgeMillis, maxAccuracyMeters,
)

internal fun LocationSample.qualifies(maxAgeMillis: Long, maxAccuracyMeters: Double): Boolean =
    isQualifiedLocationFix(ageMillis, accuracyMeters, maxAgeMillis, maxAccuracyMeters)

/** Lower is better: the reported accuracy widened by how far the user may have moved since. */
internal fun LocationSample.effectiveErrorMeters(): Double =
    accuracyMeters + ageMillis / 1_000.0 * STALE_DRIFT_METERS_PER_SECOND

/**
 * The best cached fix from [kinds] and the passive provider. This never waits for a satellite,
 * so it answers indoors at once whenever any app or the system located the device recently.
 */
internal fun bestRecentFix(
    source: PlatformLocationSource,
    kinds: List<LocationSourceKind>,
    maxAgeMillis: Long,
    maxAccuracyMeters: Double,
): LocationSample? = (kinds + LocationSourceKind.PASSIVE).distinct()
    .mapNotNull(source::lastKnown)
    .filter { it.qualifies(maxAgeMillis, maxAccuracyMeters) }
    .minByOrNull { it.effectiveErrorMeters() }

/**
 * Asks every provider in [kinds] at once. The first qualified fix wins when it is already
 * precise; otherwise the others get [graceMillis] to do better. Unfinished requests are cancelled.
 */
internal suspend fun raceCurrentFix(
    source: PlatformLocationSource,
    kinds: List<LocationSourceKind>,
    maxAgeMillis: Long,
    maxAccuracyMeters: Double,
    graceMillis: Long = BETTER_FIX_GRACE_MILLIS,
): LocationSample? {
    if (kinds.isEmpty()) return null
    return coroutineScope {
        val results = Channel<LocationSample?>(kinds.size)
        val requests = kinds.map { kind -> launch { results.send(source.currentOrNull(kind)) } }
        try {
            collectBestFix(results, kinds.size, graceMillis) { it.qualifies(maxAgeMillis, maxAccuracyMeters) }
        } finally {
            requests.forEach { it.cancel() }
        }
    }
}

private suspend fun collectBestFix(
    results: Channel<LocationSample?>,
    expected: Int,
    graceMillis: Long,
    qualifies: (LocationSample) -> Boolean,
): LocationSample? {
    var remaining = expected
    var best: LocationSample? = null
    while (remaining > 0 && best == null) {
        remaining--
        best = results.receive()?.takeIf(qualifies)
    }
    var chosen = best ?: return null
    if (chosen.accuracyMeters <= GOOD_ENOUGH_ACCURACY_METERS || remaining == 0) return chosen
    // A better fix found before the grace period ends is kept even when the period runs out.
    withTimeoutOrNull(graceMillis) {
        while (remaining > 0 && chosen.accuracyMeters > GOOD_ENOUGH_ACCURACY_METERS) {
            remaining--
            val next = results.receive()?.takeIf(qualifies)
            if (next != null && next.effectiveErrorMeters() < chosen.effectiveErrorMeters()) chosen = next
        }
    }
    return chosen
}

/** A provider failing for its own reasons must not end the race for the others. */
private suspend fun PlatformLocationSource.currentOrNull(kind: LocationSourceKind): LocationSample? = try {
    current(kind)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
} catch (_: IllegalStateException) {
    null
}
