package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.navigation.LocationServicesDisabledException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand

/** Why a read produced no position; each one tells the user something different to fix. */
internal enum class DiscoveryLocateFailure { PERMISSION, SERVICES_OFF, UNAVAILABLE }

internal fun locateFailureOf(error: Exception): DiscoveryLocateFailure = when (error) {
    is MissingLocationPermissionException, is SecurityException -> DiscoveryLocateFailure.PERMISSION
    is LocationServicesDisabledException -> DiscoveryLocateFailure.SERVICES_OFF
    else -> DiscoveryLocateFailure.UNAVAILABLE
}

/**
 * The wish to see the own position: [initial] is that of the app at its start, any other is the
 * user's. The map moves for it only while [intent] is still the last thing anybody wanted of it.
 */
internal class PendingLocate(val initial: Boolean, val generation: Long, val intent: Long)

/** One read of the device position: a fix, or the reason there is none. */
internal data class DiscoveryLocationRead(
    val fix: DiscoveryLocationFix?,
    val failure: DiscoveryLocateFailure? = null,
) {
    val permissionDenied: Boolean get() = failure == DiscoveryLocateFailure.PERMISSION
}

/**
 * QUICK answers from a cached fix and may end the wait at once. FRESH is the only read when
 * nothing was cached. REFINE follows a successful QUICK read and only nudges the map. EARLIER is
 * the last fix the system still holds, shown when FRESH found no signal.
 */
internal enum class LocatePhase { QUICK, FRESH, REFINE, EARLIER }

/** A refined fix re-centres the map only when it moved further than its own uncertainty. */
private const val MIN_RECENTER_METERS = 30.0

/** A fix coarser than this tells the station, not the spot, and is drawn as a rough position. */
internal const val ROUGH_LOCATION_ACCURACY_METERS = 150.0

/** The own point moves every second; the nearby list is sorted again only after this much movement. */
internal const val NEARBY_REMEASURE_METERS = 25.0

/** The list measured this close to the new position stays on screen until the new one is ready. */
internal const val NEARBY_KEEP_METERS = 200.0

/** How long a position no read could renew stays on the map, counted from when it was read. */
internal const val HELD_LOCATION_MAX_AGE_MILLIS = 10 * 60_000L

internal fun refinedFixMovedEnough(previous: GeoPoint?, fix: DiscoveryLocationFix): Boolean {
    previous ?: return true
    val threshold = maxOf(MIN_RECENTER_METERS, (fix.accuracyMeters ?: 0.0) / 2)
    return TourOptimizer.haversineMeters(previous, fix.coordinate) > threshold
}

internal fun DiscoveryLocateFailure.message(): String = when (this) {
    DiscoveryLocateFailure.PERMISSION -> MessageCopy.NEED_LOCATION_PERMISSION
    DiscoveryLocateFailure.SERVICES_OFF -> MessageCopy.LOCATION_OFF
    DiscoveryLocateFailure.UNAVAILABLE -> MessageCopy.NO_LOCATION
}

/** The last fix the system holds is worth asking for only when the one fresh read found no signal. */
internal fun DiscoveryLocationRead.callsForEarlierFix(phase: LocatePhase): Boolean =
    phase == LocatePhase.FRESH && fix == null && failure == DiscoveryLocateFailure.UNAVAILABLE

/**
 * Applies one locate read. [mayMove] says the user has not taken the camera elsewhere since the
 * request. A QUICK read without a fix or a failure changes nothing, so the FRESH read follows.
 * [nowMillis] is the time of the read, on the clock the age of the own point is counted on.
 */
internal fun DiscoveryUiState.located(
    phase: LocatePhase,
    read: DiscoveryLocationRead,
    initial: Boolean,
    mayMove: Boolean,
    nowMillis: Long,
    nextSequence: () -> Long,
): DiscoveryUiState {
    val fix = read.fix
    return when {
        fix != null -> locatedAt(phase, fix, initial, mayMove, nowMillis, nextSequence)
        phase == LocatePhase.QUICK && read.failure == null -> this
        phase == LocatePhase.REFINE -> refineFailed(read)
        else -> locateFailed(read, initial)
    }
}

private fun DiscoveryUiState.locatedAt(
    phase: LocatePhase,
    fix: DiscoveryLocationFix,
    initial: Boolean,
    mayMove: Boolean,
    nowMillis: Long,
    nextSequence: () -> Long,
): DiscoveryUiState {
    val refining = phase == LocatePhase.REFINE
    val earlier = phase == LocatePhase.EARLIER
    val move = mayMove && (!refining || refinedFixMovedEnough(location, fix))
    val next = withOwnPoint(fix, nowMillis, stale = earlier).copy(
        locating = false,
        locationEstablished = true,
        listMode = if (!initial && move) false else listMode,
        cameraCommand = if (move) DiscoveryCameraCommand.Locate(
            nextSequence(), fix.coordinate, discoveryLocateZoom(fix.accuracyMeters), animate = !initial,
        ) else cameraCommand,
        // The user asked where they are and gets where they were, so they are told.
        message = if (earlier && !initial) MessageCopy.EARLIER_LOCATION else message,
    )
    // A refinement that leaves the camera alone must not interrupt a viewport selection.
    return if (refining && !move) next else next.invalidatedViewport(DiscoveryViewportInvalidation.CAMERA)
}

/** No read found a position: hide the point and say what to fix when the user asked. */
private fun DiscoveryUiState.locateFailed(read: DiscoveryLocationRead, initial: Boolean): DiscoveryUiState =
    withoutOwnPoint().copy(
        locating = false,
        cameraCommand = if (read.permissionDenied && cameraCommand is DiscoveryCameraCommand.Locate) null else cameraCommand,
        message = if (initial) message else (read.failure ?: DiscoveryLocateFailure.UNAVAILABLE).message(),
    ).invalidatedViewport(DiscoveryViewportInvalidation.CAMERA)

/**
 * The map already moved on a cached fix. Without a fresh one that fix is all there is, so it stays
 * as a rough position; only a revoked permission takes it away.
 */
private fun DiscoveryUiState.refineFailed(read: DiscoveryLocationRead): DiscoveryUiState =
    if (!read.permissionDenied) copy(locating = false, isLocationStale = location != null) else withoutOwnPoint().copy(
        locating = false,
        cameraCommand = cameraCommand.takeUnless { it is DiscoveryCameraCommand.Locate },
    )

/**
 * Applies one background read of the own point; the camera never moves. A read that found no
 * signal keeps the point as a rough one until it is [HELD_LOCATION_MAX_AGE_MILLIS] old. A revoked
 * permission or a switched-off location service takes it away at once.
 */
internal fun DiscoveryUiState.refreshed(read: DiscoveryLocationRead, nowMillis: Long): DiscoveryUiState {
    val fix = read.fix
    return when {
        fix != null -> withOwnPoint(fix, nowMillis, stale = false)
        read.failure == DiscoveryLocateFailure.UNAVAILABLE && holdsLocationAt(nowMillis) ->
            copy(isLocationStale = true, locationShown = true)
        else -> withoutOwnPoint().copy(
            cameraCommand = if (read.permissionDenied && cameraCommand is DiscoveryCameraCommand.Locate) null else cameraCommand,
        )
    }
}

/** A position is held while it is young enough to still say roughly where the user is. */
private fun DiscoveryUiState.holdsLocationAt(nowMillis: Long): Boolean {
    val capturedAt = locationCapturedAtMillis ?: return false
    return location != null && nowMillis - capturedAt <= HELD_LOCATION_MAX_AGE_MILLIS
}

/** The own point at [fix]. [stale] marks a position from before, which no read could renew. */
private fun DiscoveryUiState.withOwnPoint(
    fix: DiscoveryLocationFix,
    nowMillis: Long,
    stale: Boolean,
): DiscoveryUiState = copy(
    location = fix.coordinate,
    locationAccuracyMeters = fix.accuracyMeters,
    locationCapturedAtMillis = nowMillis - fix.ageMillis,
    isLocationStale = stale,
    locationShown = true,
    // Distances to every place are only measured again once the user has moved a little.
    nearbyAnchor = nearbyAnchor
        ?.takeIf { TourOptimizer.haversineMeters(it, fix.coordinate) <= NEARBY_REMEASURE_METERS }
        ?: fix.coordinate,
)

/** No own point: nothing to draw, and nothing to measure nearby places from. */
internal fun DiscoveryUiState.withoutOwnPoint(): DiscoveryUiState = copy(
    location = null,
    locationAccuracyMeters = null,
    locationCapturedAtMillis = null,
    isLocationStale = false,
    locationShown = false,
    nearbyAnchor = null,
)
