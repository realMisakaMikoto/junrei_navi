package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand

/** Why a read produced no position; each one tells the user something different to fix. */
internal enum class DiscoveryLocateFailure { PERMISSION, SERVICES_OFF, UNAVAILABLE }

/** One read of the device position: a fix, or the reason there is none. */
internal data class DiscoveryLocationRead(
    val fix: DiscoveryLocationFix?,
    val failure: DiscoveryLocateFailure? = null,
) {
    val permissionDenied: Boolean get() = failure == DiscoveryLocateFailure.PERMISSION
}

/**
 * QUICK answers from a cached fix and may end the wait at once. FRESH is the only read when
 * nothing was cached. REFINE follows a successful QUICK read and only nudges the map.
 */
internal enum class LocatePhase { QUICK, FRESH, REFINE }

/** A refined fix re-centres the map only when it moved further than its own uncertainty. */
private const val MIN_RECENTER_METERS = 30.0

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

/**
 * Applies one locate read. [mayMove] says the user has not taken the camera elsewhere since the
 * request. A QUICK read without a fix or a failure changes nothing, so the FRESH read follows.
 */
internal fun DiscoveryUiState.located(
    phase: LocatePhase,
    read: DiscoveryLocationRead,
    initial: Boolean,
    mayMove: Boolean,
    classify: (GeoPoint) -> MapProvider?,
    nextSequence: () -> Long,
): DiscoveryUiState {
    val fix = read.fix
    return when {
        fix != null -> locatedAt(phase, fix, initial, mayMove, classify(fix.coordinate), nextSequence)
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
    classified: MapProvider?,
    nextSequence: () -> Long,
): DiscoveryUiState {
    val refining = phase == LocatePhase.REFINE
    val move = mayMove && classified != null && (!refining || refinedFixMovedEnough(location, fix))
    val next = copy(
        locating = false,
        location = fix.coordinate,
        locationProvider = classified,
        establishedLocationProvider = if (classified != null && (move || classified == provider)) classified
        else establishedLocationProvider,
        provider = if (move && classified != null) classified else provider,
        listMode = if (!initial && move) false else listMode,
        cameraCommand = if (move) DiscoveryCameraCommand.Locate(
            nextSequence(), fix.coordinate, discoveryLocateZoom(fix.accuracyMeters), animate = !initial,
        ) else cameraCommand,
    )
    // A refinement that leaves the camera alone must not interrupt a viewport selection.
    return if (refining && !move) next else next.invalidatedViewport(DiscoveryViewportInvalidation.CAMERA)
}

/** The only read failed: hide the stale point and say what to fix when the user asked. */
private fun DiscoveryUiState.locateFailed(read: DiscoveryLocationRead, initial: Boolean): DiscoveryUiState = copy(
    locating = false,
    location = null,
    locationProvider = null,
    cameraCommand = if (read.permissionDenied && cameraCommand is DiscoveryCameraCommand.Locate) null else cameraCommand,
    message = if (initial) message else (read.failure ?: DiscoveryLocateFailure.UNAVAILABLE).message(),
).invalidatedViewport(DiscoveryViewportInvalidation.CAMERA)

/** The map already moved on a cached fix; only a revoked permission is worth acting on. */
private fun DiscoveryUiState.refineFailed(read: DiscoveryLocationRead): DiscoveryUiState =
    if (!read.permissionDenied) copy(locating = false) else copy(
        locating = false,
        location = null,
        locationProvider = null,
        cameraCommand = cameraCommand.takeUnless { it is DiscoveryCameraCommand.Locate },
    )
