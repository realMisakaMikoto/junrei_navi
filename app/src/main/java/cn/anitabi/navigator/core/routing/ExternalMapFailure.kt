package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.data.network.ApiException

/** Whether a map app may still help: the route service failed or knows no route. */
internal fun isExternalMapFailure(throwable: Throwable): Boolean = when (throwable) {
    is ApiException.BaiduUnavailable,
    is ApiException.KeyMissing,
    is ApiException.KeyRejected,
    is ApiException.OwnServer,
    is ApiException.QuotaExhausted,
    is ApiException.RateLimited,
    is ApiException.UpstreamUnavailable,
    is ApiException.BackendUnavailable,
    is ApiException.Server,
    is ApiException.Http,
    is ApiException.Network,
    is ApiException.Unauthenticated,
    is ApiException.InvalidResponse,
    is ApiException.NoRoute,
    is ApiException.NotFound,
    is NoRouteException,
    is TransitSegmentUnavailableException,
    is TransitRideUnavailableException,
    -> true
    else -> false
}
