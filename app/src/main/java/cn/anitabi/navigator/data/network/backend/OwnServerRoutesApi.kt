package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.isDomestic
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.ConnectionCode
import cn.anitabi.navigator.security.KeyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * The user's own server, made from `backend/own`. It speaks the official server's v3 contract, with
 * an access code in place of the anonymous sign-in, which is never shown to it.
 */
class OwnServerRoutesApi(
    private val keys: ApiKeys,
    private val client: (ConnectionCode) -> BackendApi,
) : RoutesApi {
    private class Connection(val key: ApiKey, val api: BackendApi)

    @Volatile private var connection: Connection? = null

    override suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean,
    ): BackendMatrixResponse = ask(expectedProvider) {
        // An own server may be older than the field, so it is always asked for the full square.
        it.matrix(mode, coordinates, objective, departureTime, expectedProvider, expectedCoordinateSystem)
    }

    override suspend fun route(
        mode: TravelMode,
        locations: List<GeoPoint>,
        departureTime: String?,
        arrivalTime: String?,
        transitRoutingPreference: TransitRoutingPreference,
        transitTravelModes: Set<TransitTravelMode>,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        walkFallbackProvider: MapProvider?,
    ): BackendRouteResponse = ask(expectedProvider) {
        it.route(
            mode, locations, departureTime, arrivalTime, transitRoutingPreference, transitTravelModes,
            expectedProvider, expectedCoordinateSystem, walkFallbackProvider,
        )
    }

    /** The providers the server has keys for. Throws what is wrong when it cannot be used. */
    suspend fun check(): Set<MapProvider> {
        val providers = try {
            ask(null) { it.access() }.providers
        } catch (refused: ApiException.InvalidArgument) {
            // There is nothing in this question that could be wrong.
            throw ApiException.OwnServer(OwnServerProblem.NOT_WORKING, null, refused)
        }
        return buildSet {
            if (providers.google == BackendProviderStatus.ENABLED) add(MapProvider.GOOGLE)
            if (providers.transitous == BackendProviderStatus.ENABLED) add(MapProvider.TRANSITOUS)
        }
    }

    private suspend fun <T> ask(provider: MapProvider?, question: suspend (BackendApi) -> T): T {
        if (provider?.isDomestic == true) throw ApiException.InvalidArgument()
        // The first look at the stored code decrypts it, which is too slow for the main thread.
        val api = withContext(Dispatchers.IO) { connected() }
        return try {
            question(api)
        } catch (failure: ApiException) {
            throw asOwnServerFailure(failure, provider)
        }
    }

    /** One client for as long as the code stays the same, because it keeps the pace of the requests. */
    private fun connected(): BackendApi {
        val key = keys.key(KeyService.OWN_SERVER) ?: throw ApiException.KeyMissing(KeyService.OWN_SERVER)
        connection?.takeIf { it.key == key }?.let { return it.api }
        val code = ConnectionCode.parse(key.value) ?: throw ApiException.KeyMissing(KeyService.OWN_SERVER)
        return client(code).also { connection = Connection(key, it) }
    }
}

/** Follows no redirects, so that the access code goes to the server the user named and to no other. */
fun createOwnServerHttpClient(
    userAgentInterceptor: UserAgentInterceptor,
    json: Json,
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
): ApiHttpClient = createRouteServerHttpClient(
    userAgentInterceptor,
    json,
    builder.followRedirects(false).followSslRedirects(false),
)

/** Says whose trouble it is. What has to do with the trip and not with the server stays as it is. */
private fun asOwnServerFailure(failure: ApiException, provider: MapProvider?): ApiException = when (failure) {
    is ApiException.Unauthenticated -> ApiException.KeyRejected(KeyService.OWN_SERVER, KeyProblem.INVALID)
    is ApiException.Network -> ApiException.OwnServer(OwnServerProblem.UNREACHABLE, provider, failure)
    is ApiException.ProviderDisabled -> ApiException.OwnServer(OwnServerProblem.PROVIDER_OFF, provider, failure)
    is ApiException.UpstreamUnavailable -> ApiException.OwnServer(OwnServerProblem.UPSTREAM, provider, failure)
    is ApiException.QuotaExhausted -> ApiException.OwnServer(OwnServerProblem.QUOTA, provider, failure)
    is ApiException.BackendUnavailable, is ApiException.Server, is ApiException.Http, is ApiException.NotFound,
    is ApiException.Forbidden, is ApiException.InvalidCredentials, is ApiException.InvalidResponse,
    -> ApiException.OwnServer(OwnServerProblem.NOT_WORKING, provider, failure)
    else -> failure
}
