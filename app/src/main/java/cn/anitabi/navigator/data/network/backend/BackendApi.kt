package cn.anitabi.navigator.data.network.backend

import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.auth.IdTokenProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client for the backend's v3 routing contract: every shape comes back in WGS-84 and Japanese transit
 * is planned by Transitous, or by Google where the official server can ask it. That server picks the
 * provider from the coordinates itself. A user's own server has no region data and is told instead,
 * which is what [declaresProvider] is for.
 */
class BackendApi(
    private val httpClient: ApiHttpClient,
    private val tokenProvider: IdTokenProvider,
    private val json: Json = ApiHttpClient.defaultJson,
    private val baseUrl: String = BASE_URL,
    private val regionDataVersion: () -> String? = { null },
    private val appVersion: String = BuildConfig.VERSION_NAME,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val declaresProvider: Boolean = false,
) : RoutesApi {
    private val postMutex = Mutex()

    /** Cleared for good once the server refuses the field, as one from before it does. */
    @Volatile private var serverTakesFirstIsOriginOnly = true
    private var pacedAfterRateLimit = false
    private var nextPostAtMillis = 0L
    private var lastPostStartedAtMillis = 0L

    override suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        firstIsOriginOnly: Boolean,
    ): BackendMatrixResponse {
        require(mode != TravelMode.TRANSIT) { "Transit has no matrix request" }
        require(coordinates.size in 2..10) { "Matrix requires 2 to 10 coordinates" }
        val body = BackendMatrixRequest(
            mode = mode.backendName(),
            coordinates = coordinates.map(GeoPoint::toBackendCoordinate),
            departureTime = departureTime,
            objective = objective.name,
        )
        // Only the official server is told: a user's own server may be older and refuse the field.
        val asksFirstIsOriginOnly = firstIsOriginOnly && !declaresProvider && serverTakesFirstIsOriginOnly
        val response = if (!asksFirstIsOriginOnly) {
            postMatrix(body, expectedProvider)
        } else {
            try {
                postMatrix(body.copy(firstIsOriginOnly = true), expectedProvider)
            } catch (refused: ApiException.InvalidArgument) {
                // A server rolled back to before the field refuses it, and then the full square works.
                // Only when it does is the field dropped from now on: a refusal for any other reason
                // fails again here and leaves it as it was.
                postMatrix(body, expectedProvider).also { serverTakesFirstIsOriginOnly = false }
            }
        }
        val metadata = resolveMetadata(
            provider = response.provider,
            coordinateSystem = response.coordinateSystem,
            responseRegionDataVersion = response.regionDataVersion,
            acceptedProviders = setOf(expectedProvider),
            expectedCoordinateSystem = expectedCoordinateSystem,
        )
        return BackendMatrixResponse(
            elements = response.elements,
            provider = metadata.provider,
            coordinateSystem = metadata.coordinateSystem,
            regionDataVersion = metadata.regionDataVersion,
        )
    }

    private suspend fun postMatrix(body: BackendMatrixRequest, expectedProvider: MapProvider) = post(
        path = contractPath("matrix"),
        body = body,
        serializer = BackendMatrixRequest.serializer(),
        deserializer = BackendMatrixWireResponse.serializer(),
        extraHeaders = providerHeader(expectedProvider),
        asked = expectedProvider,
    )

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
    ): BackendRouteResponse {
        require(locations.size in 2..12) { "Route requires 2 to 12 locations" }
        require(mode != TravelMode.TRANSIT || locations.size == 2) {
            "Transit routes require exactly two locations"
        }
        require(departureTime == null || arrivalTime == null) {
            "A route cannot specify both departure and arrival time"
        }
        require(
            mode == TravelMode.TRANSIT ||
                (departureTime == null && arrivalTime == null &&
                    transitRoutingPreference == TransitRoutingPreference.RECOMMENDED &&
                    transitTravelModes.isEmpty()),
        ) {
            "Transit time and routing preferences require transit mode"
        }
        require(mode == TravelMode.TRANSIT || walkFallbackProvider == null) {
            "Only a transit route can be answered with a walk"
        }
        // The official server may have Google plan a trip within Japan, and names whoever did.
        val takesGoogleTransit = mode == TravelMode.TRANSIT &&
            expectedProvider == MapProvider.TRANSITOUS && !declaresProvider
        // Only the official server can fall back to Baidu, and only on top of an AMap route request.
        val asksBaidu = !declaresProvider && expectedProvider == MapProvider.AMAP
        val response = post(
            path = contractPath("route"),
            body = BackendRouteRequest(
                mode = mode.backendName(),
                locations = locations.map(GeoPoint::toBackendCoordinate),
                departureTime = departureTime,
                arrivalTime = arrivalTime,
                transitRoutingPreference = transitRoutingPreference
                    .takeUnless { it == TransitRoutingPreference.RECOMMENDED }
                    ?.name,
                transitTravelModes = transitTravelModes
                    .sortedBy(TransitTravelMode::ordinal)
                    .map(TransitTravelMode::name)
                    .takeIf(List<String>::isNotEmpty),
            ),
            serializer = BackendRouteRequest.serializer(),
            deserializer = BackendRouteWireResponse.serializer(),
            extraHeaders = providerHeader(expectedProvider) +
                (if (walkFallbackProvider == null) emptyMap() else mapOf(WALK_FALLBACK_HEADER to "1")) +
                (if (takesGoogleTransit) mapOf(GOOGLE_TRANSIT_HEADER to "1") else emptyMap()) +
                (if (asksBaidu) mapOf(BAIDU_HEADER to "1") else emptyMap()),
            asked = expectedProvider.takeIf { walkFallbackProvider == null || walkFallbackProvider == it },
        )
        val walkFallback = isServedWalk(response.servedMode, walkFallbackProvider)
        val metadata = resolveMetadata(
            provider = response.provider,
            coordinateSystem = response.coordinateSystem,
            responseRegionDataVersion = response.regionDataVersion,
            acceptedProviders = when {
                walkFallback -> setOfNotNull(walkFallbackProvider) +
                    (if (asksBaidu) setOf(MapProvider.BAIDU) else emptySet())
                takesGoogleTransit -> setOf(expectedProvider, MapProvider.GOOGLE)
                asksBaidu -> setOf(expectedProvider, MapProvider.BAIDU)
                else -> setOf(expectedProvider)
            },
            expectedCoordinateSystem = expectedCoordinateSystem,
        )
        return BackendRouteResponse(
            distanceMeters = response.distanceMeters,
            durationSeconds = response.durationSeconds,
            encodedPolyline = response.encodedPolyline,
            legs = response.legs,
            provider = metadata.provider,
            coordinateSystem = metadata.coordinateSystem,
            regionDataVersion = metadata.regionDataVersion,
            walkFallback = walkFallback,
        )
    }

    private fun providerHeader(provider: MapProvider): Map<String, String> =
        if (declaresProvider) mapOf(PROVIDER_HEADER to provider.name) else emptyMap()

    private fun isServedWalk(servedMode: String?, walkFallbackProvider: MapProvider?): Boolean {
        if (servedMode == null) return false
        if (servedMode != SERVED_MODE_WALK || walkFallbackProvider == null) {
            throw ApiException.InvalidResponse(IllegalStateException("Route was served in a mode that was not asked for"))
        }
        return true
    }

    /** Asks a user's own server whether it takes the access code, and for the providers it has keys for. */
    suspend fun access(): BackendAccessResponse = post(
        path = contractPath("access"),
        body = JsonObject(emptyMap()),
        serializer = JsonObject.serializer(),
        deserializer = BackendAccessResponse.serializer(),
    ).also { access ->
        if (access.apiVersion != CONTRACT_API_VERSION) {
            throw ApiException.InvalidResponse(IllegalStateException("The server speaks another version of the contract"))
        }
    }

    suspend fun policy(): BackendPolicyResponse {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/${contractPath("policy")}")
            .get()
            .build()
        return httpClient.execute(
            request = request,
            deserializer = BackendPolicyResponse.serializer(),
            errorMapper = { status, body, retryAfter -> mapBackendError(status, body, retryAfter) },
        ).also { policy ->
            if (
                policy.apiVersion != CONTRACT_API_VERSION ||
                policy.regionDataVersion.isBlank() ||
                policy.minimumAppVersion.isBlank()
            ) {
                throw ApiException.InvalidResponse(IllegalStateException("v3 routing policy is invalid"))
            }
        }
    }

    private suspend fun <RequestBody, ResponseBody> post(
        path: String,
        body: RequestBody,
        serializer: SerializationStrategy<RequestBody>,
        deserializer: DeserializationStrategy<ResponseBody>,
        extraHeaders: Map<String, String> = emptyMap(),
        asked: MapProvider? = null,
    ): ResponseBody {
        val version = regionDataVersion()?.takeIf(String::isNotBlank)
            ?: throw ApiException.RegionDataOutdated()
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/$path")
            .header(REGION_DATA_VERSION_HEADER, version)
            .header(APP_VERSION_HEADER, appVersion)
            .apply { extraHeaders.forEach { (name, value) -> header(name, value) } }
            .post(json.encodeToString(serializer, body).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return postMutex.withLock {
            // Taken when it is this request's turn, so that those who waited go on with a renewed one.
            val token = tokenProvider.idToken()
            try {
                send(request, token, deserializer, asked)
            } catch (refused: ApiException.Unauthenticated) {
                // The server looks at the token before it counts anything, so nothing is counted twice.
                val renewed = tokenProvider.tokenAfter(token) ?: throw refused
                send(request, renewed, deserializer, asked)
            }
        }
    }

    /** Waits for the pace the server asked for, and once more when it asks for it now. */
    private suspend fun <ResponseBody> send(
        unsigned: Request,
        token: String,
        deserializer: DeserializationStrategy<ResponseBody>,
        asked: MapProvider?,
    ): ResponseBody {
        val request = unsigned.newBuilder().header("Authorization", "Bearer $token").build()
        waitForPostSlot()
        markPostStarted()
        return try {
            executeOnce(request, deserializer, asked).also { scheduleNextPostIfNeeded() }
        } catch (exception: ApiException.RateLimited) {
            val retryAfterMillis = exception.retryAfterMillis ?: throw exception
            pacedAfterRateLimit = true
            nextPostAtMillis = maxOf(nextPostAtMillis, monotonicMillis() + retryAfterMillis)
            waitForPostSlot()
            markPostStarted()
            try {
                executeOnce(request, deserializer, asked)
            } finally {
                scheduleNextPostIfNeeded()
            }
        } catch (exception: Exception) {
            scheduleNextPostIfNeeded()
            throw exception
        }
    }

    private suspend fun waitForPostSlot() {
        while (true) {
            val now = monotonicMillis()
            if (pacedAfterRateLimit && now - lastPostStartedAtMillis >= PACE_RESET_MILLIS) {
                pacedAfterRateLimit = false
                nextPostAtMillis = 0L
                return
            }
            val waitMillis = (nextPostAtMillis - now).coerceAtLeast(0L)
            if (waitMillis == 0L) return
            sleeper(waitMillis)
        }
    }

    private fun markPostStarted() {
        lastPostStartedAtMillis = monotonicMillis()
    }

    private fun scheduleNextPostIfNeeded() {
        if (pacedAfterRateLimit) nextPostAtMillis = lastPostStartedAtMillis + POST_PACE_MILLIS
    }

    private suspend fun <ResponseBody> executeOnce(
        request: Request,
        deserializer: DeserializationStrategy<ResponseBody>,
        asked: MapProvider?,
    ): ResponseBody = httpClient.execute(
        request = request,
        deserializer = deserializer,
        errorMapper = { status, body, retryAfter -> mapBackendError(status, body, retryAfter, asked) },
    )

    /** The server does not say whose limit was reached, so [asked] is all there is to go by. */
    private fun mapBackendError(status: Int, body: String, retryAfter: String?, asked: MapProvider? = null): ApiException {
        val code = runCatching {
            json.decodeFromString(BackendErrorEnvelope.serializer(), body).error.code
        }.getOrNull()
        return when (code) {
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

    companion object {
        internal const val PRODUCTION_BASE_URL = "https://api.anitabi.afunnypersonlol0.site"
        internal val BASE_URL: String
            get() = BuildConfig.BACKEND_BASE_URL
        private const val POST_PACE_MILLIS = 1_000L
        private const val PACE_RESET_MILLIS = 10_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        internal const val REGION_DATA_VERSION_HEADER = "X-Anitabi-Region-Data-Version"
        internal const val APP_VERSION_HEADER = "X-Anitabi-App-Version"

        /** Asks for the walk in the same answer when there is no ride. Older servers ignore it. */
        internal const val WALK_FALLBACK_HEADER = "X-Anitabi-Walk-Fallback"

        /** Says that Google may plan a trip within Japan as well. Older servers ignore it. */
        internal const val GOOGLE_TRANSIT_HEADER = "X-Anitabi-Google-Transit"

        /** Lets the official server answer an AMap route request with Baidu as its source. */
        internal const val BAIDU_HEADER = "X-Anitabi-Baidu"

        /** Names the provider for a user's own server. The official one does not read it. */
        internal const val PROVIDER_HEADER = "X-Anitabi-Provider"
        private const val SERVED_MODE_WALK = "WALK"
        private const val CONTRACT_API_VERSION = "3"
    }

    private fun contractPath(resource: String): String = "v$CONTRACT_API_VERSION/$resource"

    private fun resolveMetadata(
        provider: MapProvider?,
        coordinateSystem: CoordinateSystem?,
        responseRegionDataVersion: String?,
        acceptedProviders: Set<MapProvider>,
        expectedCoordinateSystem: CoordinateSystem,
    ): ResolvedBackendMetadata {
        val expectedVersion = regionDataVersion()?.takeIf(String::isNotBlank)
            ?: throw ApiException.RegionDataOutdated()
        if (
            provider !in acceptedProviders ||
            coordinateSystem != expectedCoordinateSystem ||
            responseRegionDataVersion != expectedVersion
        ) {
            throw ApiException.InvalidResponse(
                IllegalStateException("Routing provider metadata does not match the request policy"),
            )
        }
        return ResolvedBackendMetadata(
            provider = requireNotNull(provider),
            coordinateSystem = requireNotNull(coordinateSystem),
            regionDataVersion = requireNotNull(responseRegionDataVersion),
        )
    }
}

private data class ResolvedBackendMetadata(
    val provider: MapProvider,
    val coordinateSystem: CoordinateSystem,
    val regionDataVersion: String,
)

private fun String?.retryAfterMillis(): Long? = this
    ?.toLongOrNull()
    ?.takeIf { it in 1..60 }
    ?.times(1_000L)

private fun TravelMode.backendName(): String = when (this) {
    TravelMode.DRIVE -> "DRIVE"
    TravelMode.BIKE -> "BICYCLE"
    TravelMode.WALK -> "WALK"
    TravelMode.TRANSIT -> "TRANSIT"
}

private fun GeoPoint.toBackendCoordinate() = BackendCoordinate(latitude, longitude)

@Serializable
data class BackendCoordinate(
    val latitude: Double,
    val longitude: Double,
)

@Serializable
data class BackendMatrixRequest(
    val mode: String,
    val coordinates: List<BackendCoordinate>,
    val departureTime: String? = null,
    val objective: String,
    /** Left out unless true, so the request is exactly what older servers know. */
    val firstIsOriginOnly: Boolean? = null,
)

@Serializable
data class BackendRouteRequest(
    val mode: String,
    val locations: List<BackendCoordinate>,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val transitRoutingPreference: String? = null,
    val transitTravelModes: List<String>? = null,
)

@Serializable
private data class BackendMatrixWireResponse(
    val elements: List<BackendMatrixElement> = emptyList(),
    val provider: MapProvider? = null,
    val coordinateSystem: CoordinateSystem? = null,
    val regionDataVersion: String? = null,
)

@Serializable
private data class BackendRouteWireResponse(
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val legs: List<BackendRouteLeg> = emptyList(),
    val provider: MapProvider? = null,
    val coordinateSystem: CoordinateSystem? = null,
    val regionDataVersion: String? = null,
    val servedMode: String? = null,
)

@Serializable
data class BackendPolicyResponse(
    val apiVersion: String,
    val regionDataVersion: String,
    val minimumAppVersion: String,
    val providers: BackendPolicyProviders,
)

@Serializable
data class BackendAccessResponse(
    val apiVersion: String,
    val providers: BackendPolicyProviders,
)

@Serializable
data class BackendPolicyProviders(
    val google: BackendProviderStatus,
    val amap: BackendProviderStatus,
    val transitous: BackendProviderStatus = BackendProviderStatus.DISABLED,
)

@Serializable
enum class BackendProviderStatus {
    @SerialName("enabled")
    ENABLED,

    @SerialName("disabled")
    DISABLED,
}

@Serializable
private data class BackendErrorEnvelope(val error: BackendError)

@Serializable
private data class BackendError(val code: String)
