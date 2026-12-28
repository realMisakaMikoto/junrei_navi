package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.network.ApiException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the server itself calls the error; null where something in front of it answered. */
internal fun Json.backendErrorCode(body: String): String? =
    runCatching { decodeFromString(BackendErrorEnvelope.serializer(), body).error.code }.getOrNull()

/** The server does not say whose limit was reached, so [asked] is all there is to go by. */
internal fun Json.backendError(status: Int, body: String, retryAfter: String?, asked: MapProvider? = null): ApiException {
    return when (backendErrorCode(body)) {
        "UNAUTHENTICATED" -> ApiException.Unauthenticated()
        "INVALID_ARGUMENT" -> ApiException.InvalidArgument()
        "NO_ROUTE" -> ApiException.NoRoute()
        "QUOTA_EXHAUSTED" -> ApiException.QuotaExhausted(asked = asked)
        "RATE_LIMITED" -> if (status == 429) {
            ApiException.RateLimited(retryAfter.retryAfterMillis())
        } else {
            ApiException.InvalidResponse(IllegalStateException("RATE_LIMITED requires HTTP 429"))
        }
        "UPSTREAM_UNAVAILABLE" -> ApiException.UpstreamUnavailable()
        "BACKEND_UNAVAILABLE" -> ApiException.BackendUnavailable()
        "PROVIDER_DISABLED" -> ApiException.ProviderDisabled()
        "MIXED_MAP_PROVIDERS" -> ApiException.MixedMapProviders()
        "MIXED_TRANSIT_REGIONS" -> ApiException.MixedTransitRegions()
        "REGION_UNRESOLVED" -> ApiException.RegionUnresolved()
        "REGION_DATA_OUTDATED" -> ApiException.RegionDataOutdated()
        "CLIENT_UPGRADE_REQUIRED" -> ApiException.ClientUpgradeRequired()
        else -> when (status) {
            400 -> ApiException.InvalidArgument()
            401 -> ApiException.Unauthenticated()
            429 -> ApiException.RateLimited()
            426 -> ApiException.ClientUpgradeRequired()
            // The server names its own errors. Without a name, what stands in front of it answered.
            404, in 500..599 -> ApiException.BackendUnavailable()
            else -> ApiException.Http(status)
        }
    }
}

private fun String?.retryAfterMillis(): Long? = this
    ?.toLongOrNull()
    ?.takeIf { it in 1..60 }
    ?.times(1_000L)

@Serializable
private data class BackendErrorEnvelope(val error: BackendError)

@Serializable
private data class BackendError(val code: String)
