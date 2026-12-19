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
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client for the backend's v3 routing contract: every shape comes back in WGS-84, Japanese transit
 * is planned by Transitous, and the backend picks the provider from the coordinates.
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
) {
    private val postMutex = Mutex()
    private var pacedAfterRateLimit = false
    private var nextPostAtMillis = 0L
    private var lastPostStartedAtMillis = 0L
    suspend fun matrix(
        mode: TravelMode,
        coordinates: List<GeoPoint>,
        objective: RouteObjective,
        departureTime: String? = null,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
    ): BackendMatrixResponse {
        require(mode != TravelMode.TRANSIT) { "Transit has no matrix request" }
        require(coordinates.size in 2..10) { "Matrix requires 2 to 10 coordinates" }
        val response = post(
            path = contractPath("matrix"),
            body = BackendMatrixRequest(
                mode = mode.backendName(),
                coordinates = coordinates.map(GeoPoint::toBackendCoordinate),
                departureTime = departureTime,
                objective = objective.name,
            ),
            serializer = BackendMatrixRequest.serializer(),
            deserializer = BackendMatrixWireResponse.serializer(),
        )
        val metadata = resolveMetadata(
            provider = response.provider,
            coordinateSystem = response.coordinateSystem,
            responseRegionDataVersion = response.regionDataVersion,
            expectedProvider = expectedProvider,
            expectedCoordinateSystem = expectedCoordinateSystem,
        )
        return BackendMatrixResponse(
            elements = response.elements,
            provider = metadata.provider,
            coordinateSystem = metadata.coordinateSystem,
            regionDataVersion = metadata.regionDataVersion,
        )
    }

    suspend fun route(
        mode: TravelMode,
        locations: List<GeoPoint>,
        departureTime: String? = null,
        arrivalTime: String? = null,
        transitRoutingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
        transitTravelModes: Set<TransitTravelMode> = emptySet(),
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
        walkFallbackProvider: MapProvider? = null,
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
            extraHeaders = if (walkFallbackProvider == null) emptyMap() else mapOf(WALK_FALLBACK_HEADER to "1"),
        )
        val walkFallback = isServedWalk(response.servedMode, walkFallbackProvider)
        val metadata = resolveMetadata(
            provider = response.provider,
            coordinateSystem = response.coordinateSystem,
            responseRegionDataVersion = response.regionDataVersion,
            expectedProvider = walkFallbackProvider?.takeIf { walkFallback } ?: expectedProvider,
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

    private fun isServedWalk(servedMode: String?, walkFallbackProvider: MapProvider?): Boolean {
        if (servedMode == null) return false
        if (servedMode != SERVED_MODE_WALK || walkFallbackProvider == null) {
            throw ApiException.InvalidResponse(IllegalStateException("Route was served in a mode that was not asked for"))
        }
        return true
    }

    suspend fun policy(): BackendPolicyResponse {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/${contractPath("policy")}")
            .get()
            .build()
        return httpClient.execute(
            request = request,
            deserializer = BackendPolicyResponse.serializer(),
            errorMapper = ::mapBackendError,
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
    ): ResponseBody {
        val token = tokenProvider.idToken()
        val version = regionDataVersion()?.takeIf(String::isNotBlank)
            ?: throw ApiException.RegionDataOutdated()
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/$path")
            .header("Authorization", "Bearer $token")
            .header(REGION_DATA_VERSION_HEADER, version)
            .header(APP_VERSION_HEADER, appVersion)
            .apply { extraHeaders.forEach { (name, value) -> header(name, value) } }
            .post(json.encodeToString(serializer, body).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return postMutex.withLock {
            waitForPostSlot()
            markPostStarted()
            try {
                executeOnce(request, deserializer).also { scheduleNextPostIfNeeded() }
            } catch (exception: ApiException.RateLimited) {
                val retryAfterMillis = exception.retryAfterMillis ?: throw exception
                pacedAfterRateLimit = true
                nextPostAtMillis = maxOf(nextPostAtMillis, monotonicMillis() + retryAfterMillis)
                waitForPostSlot()
                markPostStarted()
                try {
                    executeOnce(request, deserializer)
                } finally {
                    scheduleNextPostIfNeeded()
                }
            } catch (exception: Exception) {
                scheduleNextPostIfNeeded()
                throw exception
            }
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
    ): ResponseBody = httpClient.execute(
        request = request,
        deserializer = deserializer,
        errorMapper = ::mapBackendError,
    )

    private fun mapBackendError(status: Int, body: String, retryAfter: String?): ApiException {
        val code = runCatching {
            json.decodeFromString(BackendErrorEnvelope.serializer(), body).error.code
        }.getOrNull()
        return when (code) {
            "UNAUTHENTICATED" -> ApiException.Unauthenticated()
            "INVALID_ARGUMENT" -> ApiException.InvalidArgument()
            "NO_ROUTE" -> ApiException.NoRoute()
            "QUOTA_EXHAUSTED" -> ApiException.QuotaExhausted()
            "RATE_LIMITED" -> if (status == 429) {
                ApiException.RateLimited(retryAfter.retryAfterMillis())
            } else {
                ApiException.InvalidResponse(IllegalStateException("RATE_LIMITED requires HTTP 429"))
            }
            "UPSTREAM_UNAVAILABLE" -> ApiException.UpstreamUnavailable()
            "BACKEND_UNAVAILABLE" -> ApiException.BackendUnavailable()
            "MIXED_MAP_PROVIDERS" -> ApiException.MixedMapProviders()
            "MIXED_TRANSIT_REGIONS" -> ApiException.MixedTransitRegions()
            "REGION_UNRESOLVED" -> ApiException.RegionUnresolved()
            "REGION_DATA_OUTDATED" -> ApiException.RegionDataOutdated()
            "CLIENT_UPGRADE_REQUIRED" -> ApiException.ClientUpgradeRequired()
            else -> when (status) {
                400 -> ApiException.InvalidArgument()
                401 -> ApiException.Unauthenticated()
                404 -> ApiException.BackendUnavailable()
                429 -> ApiException.RateLimited()
                426 -> ApiException.ClientUpgradeRequired()
                503 -> ApiException.BackendUnavailable()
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
        private const val SERVED_MODE_WALK = "WALK"
        private const val CONTRACT_API_VERSION = "3"
    }

    private fun contractPath(resource: String): String = "v$CONTRACT_API_VERSION/$resource"

    private fun resolveMetadata(
        provider: MapProvider?,
        coordinateSystem: CoordinateSystem?,
        responseRegionDataVersion: String?,
        expectedProvider: MapProvider,
        expectedCoordinateSystem: CoordinateSystem,
    ): ResolvedBackendMetadata {
        val expectedVersion = regionDataVersion()?.takeIf(String::isNotBlank)
            ?: throw ApiException.RegionDataOutdated()
        if (
            provider != expectedProvider ||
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

interface BackendProviderMetadata {
    val provider: MapProvider
    val coordinateSystem: CoordinateSystem
    val regionDataVersion: String
}

data class BackendMatrixResponse(
    val elements: List<BackendMatrixElement>,
    override val provider: MapProvider,
    override val coordinateSystem: CoordinateSystem,
    override val regionDataVersion: String,
) : BackendProviderMetadata

@Serializable
private data class BackendMatrixWireResponse(
    val elements: List<BackendMatrixElement> = emptyList(),
    val provider: MapProvider? = null,
    val coordinateSystem: CoordinateSystem? = null,
    val regionDataVersion: String? = null,
)

@Serializable
data class BackendMatrixElement(
    val originIndex: Int,
    val destinationIndex: Int,
    val status: String,
    val distanceMeters: Double? = null,
    val durationSeconds: Double? = null,
)

data class BackendRouteResponse(
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val legs: List<BackendRouteLeg> = emptyList(),
    override val provider: MapProvider,
    override val coordinateSystem: CoordinateSystem,
    override val regionDataVersion: String,
    /** The route is a walk given in place of the transit that was asked for. */
    val walkFallback: Boolean = false,
) : BackendProviderMetadata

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
data class BackendRouteLeg(
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val steps: List<BackendRouteStep> = emptyList(),
)

@Serializable
data class BackendRouteStep(
    val travelMode: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String? = null,
    val instruction: String? = null,
    val maneuver: String? = null,
    val transit: BackendTransitDetails? = null,
)

@Serializable
data class BackendTransitDetails(
    val departureStop: String? = null,
    val arrivalStop: String? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val departureTimeZone: String? = null,
    val arrivalTimeZone: String? = null,
    val lineName: String? = null,
    val lineShortName: String? = null,
    val headsign: String? = null,
    val vehicleName: String? = null,
    val vehicleType: String? = null,
    val stopCount: Int? = null,
)

@Serializable
data class BackendPolicyResponse(
    val apiVersion: String,
    val regionDataVersion: String,
    val minimumAppVersion: String,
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
