package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.region.JapanRegionDataException
import cn.anitabi.navigator.core.region.JourneyProviderResolutionException
import cn.anitabi.navigator.core.region.TerritoryRegionDataException
import cn.anitabi.navigator.core.routing.MixedTransitRegionException
import cn.anitabi.navigator.core.routing.NoRouteException
import cn.anitabi.navigator.core.routing.TransitRideUnavailableException
import cn.anitabi.navigator.core.routing.TransitSegmentUnavailableException
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.baidu.BaiduProblem
import cn.anitabi.navigator.data.network.QuotaStop
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.navigation.LocationServicesDisabledException
import cn.anitabi.navigator.navigation.LocationUnavailableException
import cn.anitabi.navigator.navigation.MissingLocationPermissionException
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.copy.keyFailureMessage
import kotlinx.coroutines.CancellationException

/** The route came back, but the phone could not keep it. */
internal class PlannerStorageException(cause: Throwable) : Exception("The planned trip could not be stored", cause)

/** Runs [write] and tells a full or broken storage from a route that could not be found. */
internal inline fun <T> storing(write: () -> T): T = try {
    write()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    throw PlannerStorageException(failure)
}

/**
 * One plain sentence for a failure. What an exception says itself is meant for the log, not for
 * the user. [isOffline] tells a phone without any network from a service that is out of reach.
 */
internal fun plannerFailureMessage(throwable: Throwable, isOffline: Boolean = false): String = when (throwable) {
    is ApiException.Network if isOffline -> RouteErrorCopy.OFFLINE
    is ApiException -> serviceFailureMessage(throwable)
    is JourneyProviderResolutionException.MixedMapProviders -> RouteErrorCopy.MIXED_MAPS
    is JourneyProviderResolutionException.MixedTransitRegions, is MixedTransitRegionException -> RouteErrorCopy.MIXED_TRANSIT
    is JourneyProviderResolutionException.RegionUnresolved -> RouteErrorCopy.REGION_UNKNOWN
    is TransitSegmentUnavailableException -> RouteErrorCopy.segment(throwable.segmentNumber, throwable.segmentCount)
    is TransitRideUnavailableException -> RouteErrorCopy.NO_TRANSIT_RIDE
    is JapanRegionDataException, is TerritoryRegionDataException -> RouteErrorCopy.REGION_DATA
    is InvalidTransitScheduleException -> throwable.reason
    is NoRouteException -> RouteErrorCopy.UNREACHABLE
    is MissingLocationPermissionException -> RouteErrorCopy.NEED_LOCATION
    is LocationServicesDisabledException -> MessageCopy.LOCATION_OFF
    is LocationUnavailableException -> RouteErrorCopy.NO_LOCATION
    is ConcurrentTourUpdateException -> RouteErrorCopy.CHANGED
    is PlannerStorageException -> RouteErrorCopy.NOT_SAVED
    else -> RouteErrorCopy.FAILED
}

private fun serviceFailureMessage(failure: ApiException): String = when (failure) {
    is ApiException.BaiduUnavailable -> when (failure.reason) {
        BaiduProblem.NO_KEY -> "这个安装包未配置百度路线，请使用外部地图"
        BaiduProblem.CONSENT -> "百度路线未启用，可在设置的隐私选项中开启"
        BaiduProblem.AUTH -> "百度路线授权未通过，请检查应用版本或使用外部地图"
        BaiduProblem.TIMEOUT -> "百度路线请求超时，请重试或使用外部地图"
        BaiduProblem.SDK -> "百度路线暂时不可用，请重试或使用外部地图"
    }
    is ApiException.Unauthenticated -> RouteErrorCopy.SIGN_IN
    is ApiException.InvalidArgument -> RouteErrorCopy.BAD_REQUEST
    is ApiException.NoRoute, is ApiException.NotFound -> PlannerCopy.NO_ROUTE
    is ApiException.KeyMissing, is ApiException.KeyRejected, is ApiException.OwnServer, is ApiException.QuotaExhausted ->
        keyFailureMessage(failure) ?: RouteErrorCopy.FAILED
    is ApiException.RateLimited -> RouteErrorCopy.RATE_LIMITED
    is ApiException.UpstreamUnavailable, is ApiException.ProviderDisabled -> RouteErrorCopy.UPSTREAM
    is ApiException.MixedMapProviders -> RouteErrorCopy.MIXED_MAPS
    is ApiException.MixedTransitRegions -> RouteErrorCopy.MIXED_TRANSIT
    is ApiException.RegionUnresolved -> RouteErrorCopy.REGION_UNKNOWN
    is ApiException.RegionDataOutdated -> RouteErrorCopy.REGION_OUTDATED
    is ApiException.ClientUpgradeRequired -> RouteErrorCopy.UPGRADE
    is ApiException.BackendUnavailable, is ApiException.Server -> RouteErrorCopy.SERVICE_DOWN
    is ApiException.InvalidResponse -> RouteErrorCopy.BAD_RESPONSE
    is ApiException.InvalidCredentials, is ApiException.Forbidden, is ApiException.Http -> RouteErrorCopy.FAILED
    is ApiException.Network -> RouteErrorCopy.NETWORK
}

/** What the failure is about, which decides its heading and the way out offered with it. */
internal fun plannerProblem(throwable: Throwable): PlannerProblem = when (throwable) {
    is LocationServicesDisabledException -> PlannerProblem.LOCATION_OFF
    is MissingLocationPermissionException -> PlannerProblem.START_LOCATION
    is LocationUnavailableException -> PlannerProblem.NO_POSITION
    is PlannerStorageException -> PlannerProblem.SAVE
    is ApiException.Unauthenticated -> PlannerProblem.ROUTE_SERVICE
    is ApiException.KeyMissing, is ApiException.KeyRejected, is ApiException.OwnServer -> PlannerProblem.ROUTE_SERVICE
    is ApiException.QuotaExhausted if throwable.stop != QuotaStop.NOT_COUNTED -> PlannerProblem.ROUTE_SERVICE
    else -> PlannerProblem.ROUTE
}

internal fun unavailableRouteSegmentDetails(
    throwable: Throwable,
    state: PlannerUiState,
): UnavailableRouteSegment? {
    val failure = throwable as? TransitSegmentUnavailableException ?: return null

    fun endpoint(coordinate: GeoPoint): UnavailableRouteEndpoint {
        val point = state.selectedPoints.firstOrNull { it.coordinate == coordinate }
        val name = point?.name ?: if (state.startsHere) RouteMapCopy.CURRENT_LOCATION else RouteErrorCopy.START
        return UnavailableRouteEndpoint(name = name, coordinate = coordinate)
    }

    return UnavailableRouteSegment(
        segmentNumber = failure.segmentNumber,
        segmentCount = failure.segmentCount,
        origin = endpoint(failure.from),
        destination = endpoint(failure.to),
    )
}
