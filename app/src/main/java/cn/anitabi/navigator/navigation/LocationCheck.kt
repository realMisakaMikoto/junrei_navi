package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.navigation.location.BaiduAnswer
import cn.anitabi.navigator.navigation.location.TraceMinute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** How long one provider may take to answer before the check writes it off. */
internal const val LOCATION_CHECK_TIMEOUT_MILLIS = 20_000L

/** Every provider the check reports on, in the order the report lists them. */
internal val LOCATION_CHECK_KINDS = listOf(
    LocationSourceKind.FUSED, LocationSourceKind.NETWORK, LocationSourceKind.GPS, LocationSourceKind.PASSIVE,
)

/** What the phone is, for reading a report later. Nothing here says where the phone is. */
internal data class LocationCheckDevice(val apiLevel: Int, val manufacturer: String, val model: String)

/** A cached fix reduced to how old and how exact it is. */
internal data class LocationCheckCache(val ageMillis: Long, val accuracyMeters: Double)

/** Why a provider was not asked for a current fix. */
internal enum class LocationCheckSkip { CACHE_ONLY, NO_PERMISSION, MISSING, SWITCHED_OFF, NEEDS_PRECISE_PERMISSION }

/** How one request for a current fix ended. No variant can hold a coordinate. */
internal sealed interface LocationCheckAnswer {
    data class NotAsked(val reason: LocationCheckSkip) : LocationCheckAnswer

    /** [ageMillis] matters: the platform may answer with a fix it already had. */
    data class Fix(val accuracyMeters: Double, val ageMillis: Long, val tookMillis: Long) : LocationCheckAnswer

    data class NoFix(val tookMillis: Long) : LocationCheckAnswer

    data class TimedOut(val waitedMillis: Long) : LocationCheckAnswer

    /** [error] is the exception's class name only; its message is never kept. */
    data class Failed(val error: String, val tookMillis: Long) : LocationCheckAnswer
}

internal data class LocationSourceCheck(
    val kind: LocationSourceKind,
    val exists: Boolean,
    val enabled: Boolean,
    val cache: LocationCheckCache?,
    val answer: LocationCheckAnswer,
)

/**
 * What every platform provider said when asked once. It is built from ages, accuracies and
 * durations only, so it can be shown and copied without giving a position away.
 */
internal data class LocationCheckReport(
    val device: LocationCheckDevice,
    val locationEnabled: Boolean,
    val permission: LocationPermissionState,
    val sources: List<LocationSourceCheck>,
    /** The location services beside the system's own; empty where the caller did not look. */
    val services: LocationServicesCheck? = null,
    /** How the sources did in the last hours. */
    val trace: List<TraceMinute> = emptyList(),
)

/** Whether Baidu location may run and what it last said. No variant can hold a coordinate. */
internal sealed interface BaiduLocationCheck {
    /** This build carries no Baidu key. */
    data object NoKey : BaiduLocationCheck
    data object NeedsPrecise : BaiduLocationCheck
    data object NotAsked : BaiduLocationCheck
    data object Declined : BaiduLocationCheck

    /** Agreed, and not running: the user is not in mainland China, or may not be located. */
    data object Idle : BaiduLocationCheck

    /** Agreed and wanted here, but the service could not be brought up on this phone. */
    data object StartFailed : BaiduLocationCheck

    /** Running; [last] is what Baidu answered last, null before the first time. */
    data class Running(val last: BaiduAnswer?) : BaiduLocationCheck
}

internal data class LocationServicesCheck(val googleAvailable: Boolean, val baidu: BaiduLocationCheck)

/**
 * Asks FUSED, NETWORK and GPS for one current fix each, all at once, and reads every cached fix.
 * A provider that never answers costs [timeoutMillis] and holds nobody else up. Cancelling the
 * caller cancels every request. [elapsedMillis] is a monotonic clock used only for durations.
 */
internal suspend fun runLocationCheck(
    source: PlatformLocationSource,
    permission: LocationPermissionState,
    device: LocationCheckDevice,
    elapsedMillis: () -> Long,
    timeoutMillis: Long = LOCATION_CHECK_TIMEOUT_MILLIS,
): LocationCheckReport = coroutineScope {
    val sources = LOCATION_CHECK_KINDS.map { kind ->
        async { checkSource(source, kind, permission, elapsedMillis, timeoutMillis) }
    }
    LocationCheckReport(
        device = device,
        locationEnabled = source.locationEnabled(),
        permission = permission,
        sources = sources.awaitAll(),
    )
}

private suspend fun checkSource(
    source: PlatformLocationSource,
    kind: LocationSourceKind,
    permission: LocationPermissionState,
    elapsedMillis: () -> Long,
    timeoutMillis: Long,
): LocationSourceCheck {
    val exists = source.hasProvider(kind)
    val enabled = exists && source.providerEnabled(kind)
    // Read before asking: a fresh fix would replace the cached one.
    val cache = source.lastKnown(kind)?.let { LocationCheckCache(it.ageMillis, it.accuracyMeters) }
    val skip = skipReason(kind, permission, exists, enabled)
    val answer = if (skip == null) askOnce(source, kind, elapsedMillis, timeoutMillis) else LocationCheckAnswer.NotAsked(skip)
    return LocationSourceCheck(kind, exists, enabled, cache, answer)
}

private fun skipReason(
    kind: LocationSourceKind,
    permission: LocationPermissionState,
    exists: Boolean,
    enabled: Boolean,
): LocationCheckSkip? = when {
    kind == LocationSourceKind.PASSIVE -> LocationCheckSkip.CACHE_ONLY
    !permission.approximate && !permission.precise -> LocationCheckSkip.NO_PERMISSION
    !exists -> LocationCheckSkip.MISSING
    !enabled -> LocationCheckSkip.SWITCHED_OFF
    kind == LocationSourceKind.GPS && !permission.precise -> LocationCheckSkip.NEEDS_PRECISE_PERMISSION
    else -> null
}

/** Wraps a nullable result so that "answered with nothing" and "timed out" stay apart. */
private class Answered(val sample: LocationSample?)

private suspend fun askOnce(
    source: PlatformLocationSource,
    kind: LocationSourceKind,
    elapsedMillis: () -> Long,
    timeoutMillis: Long,
): LocationCheckAnswer {
    val startedAt = elapsedMillis()
    return try {
        val answered = withTimeoutOrNull(timeoutMillis) { Answered(source.current(kind)) }
        val took = elapsedMillis() - startedAt
        val sample = answered?.sample
        when {
            answered == null -> LocationCheckAnswer.TimedOut(took)
            sample == null -> LocationCheckAnswer.NoFix(took)
            else -> LocationCheckAnswer.Fix(sample.accuracyMeters, sample.ageMillis, took)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        // One provider failing for its own reasons is a finding, not a reason to end the check.
        val name = error.javaClass.simpleName.ifEmpty { error.javaClass.name }
        LocationCheckAnswer.Failed(name, elapsedMillis() - startedAt)
    }
}
