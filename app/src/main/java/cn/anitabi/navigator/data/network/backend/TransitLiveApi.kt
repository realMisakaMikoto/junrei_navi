package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Tells when the next bus of a planned ride reaches the stop where the user gets on. */
fun interface TransitLiveApi {
    /** An answer without a time is a proper one: nobody knows when this bus comes. */
    suspend fun arrival(request: TransitLiveRequest): BackendTransitLiveResponse
}

/** One bus ride, with no more than it takes to find it. The coordinates are in WGS-84. */
@Serializable
data class TransitLiveRequest(
    val lineName: String,
    val direction: String? = null,
    val departureStop: String,
    val arrivalStop: String,
    val boarding: BackendCoordinate,
    val alighting: BackendCoordinate,
)

@Serializable
data class BackendTransitLiveResponse(
    val etaSeconds: Long? = null,
    /** When the server asked its source, in UTC. */
    val observedAt: String? = null,
    /** Remaining stops to the boarding point, not the length of the passenger's trip. */
    val stopsAway: Int? = null,
)

/** Only the official server knows when buses come. Whoever picked another source has nothing sent to it. */
class SelectedTransitLiveApi(
    private val source: () -> RouteSource,
    official: () -> TransitLiveApi,
) : TransitLiveApi {
    /** Made when it is first needed: it signs in without a name, which nobody else wants. */
    private val official by lazy(official)

    override suspend fun arrival(request: TransitLiveRequest): BackendTransitLiveResponse = when (source()) {
        RouteSource.OFFICIAL -> official.arrival(request)
        RouteSource.OWN_KEYS, RouteSource.OWN_SERVER -> BackendTransitLiveResponse()
    }
}

/**
 * The official server's answer. It has a client of its own, so that it neither waits behind a route
 * that is being planned nor holds one up.
 */
class OfficialTransitLiveApi(
    private val httpClient: ApiHttpClient,
    private val tokenProvider: IdTokenProvider,
    private val json: Json = ApiHttpClient.defaultJson,
    private val baseUrl: String = BackendApi.BASE_URL,
    private val regionDataVersion: () -> String?,
    private val appVersion: String = BuildConfig.VERSION_NAME,
) : TransitLiveApi {
    /** The server is older than this question or has it switched off; it is not asked again until the app is restarted. */
    @Volatile private var isSwitchedOff = false

    override suspend fun arrival(request: TransitLiveRequest): BackendTransitLiveResponse {
        if (isSwitchedOff) return BackendTransitLiveResponse()
        val version = regionDataVersion()?.takeIf(String::isNotBlank) ?: throw ApiException.RegionDataOutdated()
        val unsigned = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/$PATH")
            .header(BackendApi.REGION_DATA_VERSION_HEADER, version)
            .header(BackendApi.APP_VERSION_HEADER, appVersion)
            .post(json.encodeToString(TransitLiveRequest.serializer(), request).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val token = tokenProvider.idToken()
        return try {
            try {
                send(unsigned, token)
            } catch (refused: ApiException.Unauthenticated) {
                send(unsigned, tokenProvider.tokenAfter(token) ?: throw refused)
            }
        } catch (failure: ApiException) {
            // Set by the answer itself: a server that is only being restarted is asked again.
            if (isSwitchedOff) BackendTransitLiveResponse() else throw failure
        }
    }

    private suspend fun send(unsigned: Request, token: String): BackendTransitLiveResponse = httpClient.execute(
        request = unsigned.newBuilder().header("Authorization", "Bearer $token").build(),
        deserializer = BackendTransitLiveResponse.serializer(),
        errorMapper = { status, body, retryAfter ->
            if (status == NOT_FOUND || json.backendErrorCode(body) == BACKEND_UNAVAILABLE) isSwitchedOff = true
            json.backendError(status, body, retryAfter)
        },
    )

    private companion object {
        const val PATH = "v3/transit/live"
        const val NOT_FOUND = 404
        const val BACKEND_UNAVAILABLE = "BACKEND_UNAVAILABLE"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/** An arrival that takes longer to look up is of no use any more, and the next question is near. */
private const val LIVE_SILENCE_LIMIT_SECONDS = 5L

fun createTransitLiveHttpClient(
    userAgentInterceptor: UserAgentInterceptor,
    json: Json,
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
): ApiHttpClient = ApiHttpClient(
    userAgentInterceptor = userAgentInterceptor,
    json = json,
    clientBuilder = builder
        .followRedirects(false)
        .readTimeout(LIVE_SILENCE_LIMIT_SECONDS, TimeUnit.SECONDS),
)
