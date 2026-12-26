package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.backend.BackendMatrixElement
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal data class GoogleOptions(
    val baseUrl: HttpUrl = "https://routes.googleapis.com/".toHttpUrl(),
    val timeoutMillis: Long = 8_000L,
)

/**
 * Google Routes, asked with the user's own key. A port of the official server's Google client with
 * the same fields, so that every request stays in the cheapest price class. Each one is counted
 * before it is sent.
 */
internal class GoogleRoutesClient(
    private val http: ProviderHttp,
    private val keys: ApiKeys,
    private val usage: ProviderUsageMeter,
    private val options: GoogleOptions = GoogleOptions(),
) {
    suspend fun matrix(mode: TravelMode, coordinates: List<GeoPoint>): List<BackendMatrixElement> {
        val answer = post(
            path = "distanceMatrix/v2:computeRouteMatrix",
            fields = MATRIX_FIELDS,
            body = matrixBody(mode, coordinates),
            counter = UsageCounter.GOOGLE_MATRIX,
            units = coordinates.size * coordinates.size,
        )
        val elements = answer.requireArray().map(::readGoogleMatrixElement)
        if (elements.none { it.status == "OK" && it.originIndex != it.destinationIndex }) throw ApiException.NoRoute()
        return elements
    }

    suspend fun route(query: RouteQuery): ProviderRoute {
        val answer = post(
            path = "directions/v2:computeRoutes",
            fields = ROUTE_FIELDS,
            body = routeBody(query),
            counter = UsageCounter.GOOGLE_ROUTES,
            units = 1,
        ).requireObject()
        // Google leaves out empty lists, so "no route" can arrive as an empty object.
        if (answer.isEmpty()) throw ApiException.NoRoute()
        return readGoogleRoute(answer["routes"].requireArray().firstOrNull() ?: throw ApiException.NoRoute())
    }

    /** One short walk between two fixed places. It counts like any other route. */
    suspend fun checkKey() {
        route(RouteQuery(TravelMode.WALK, KEY_CHECK_PLACES))
    }

    private suspend fun post(
        path: String,
        fields: String,
        body: JsonObject,
        counter: UsageCounter,
        units: Int,
    ): JsonElement {
        val key = keys.key(KeyService.GOOGLE) ?: throw ApiException.KeyMissing(KeyService.GOOGLE)
        usage.reserve(counter, units)
        val request = Request.Builder()
            .url(options.baseUrl.newBuilder().addPathSegments(path).build())
            .header("X-Goog-Api-Key", key.value)
            .header("X-Goog-FieldMask", fields)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return http.json(request, options.timeoutMillis, ::googleFailure)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val MATRIX_FIELDS = "originIndex,destinationIndex,status,condition,distanceMeters,duration"
        val ROUTE_FIELDS = listOf(
            "routes.distanceMeters",
            "routes.duration",
            "routes.polyline.encodedPolyline",
            "routes.legs.distanceMeters",
            "routes.legs.duration",
            "routes.legs.polyline.encodedPolyline",
            "routes.legs.steps.distanceMeters",
            "routes.legs.steps.staticDuration",
            "routes.legs.steps.polyline.encodedPolyline",
            "routes.legs.steps.navigationInstruction.instructions",
            "routes.legs.steps.navigationInstruction.maneuver",
            "routes.legs.steps.travelMode",
            "routes.legs.steps.transitDetails.stopDetails",
            "routes.legs.steps.transitDetails.localizedValues.departureTime.timeZone",
            "routes.legs.steps.transitDetails.localizedValues.arrivalTime.timeZone",
            "routes.legs.steps.transitDetails.transitLine.name",
            "routes.legs.steps.transitDetails.transitLine.nameShort",
            "routes.legs.steps.transitDetails.transitLine.color",
            "routes.legs.steps.transitDetails.transitLine.textColor",
            "routes.legs.steps.transitDetails.transitLine.vehicle.name.text",
            "routes.legs.steps.transitDetails.transitLine.vehicle.type",
            "routes.legs.steps.transitDetails.headsign",
            "routes.legs.steps.transitDetails.stopCount",
        ).joinToString(",")

        /** Two corners near Tokyo Station, the same for everyone. */
        val KEY_CHECK_PLACES = listOf(GeoPoint(35.6813, 139.7660), GeoPoint(35.6809, 139.7640))
    }
}

/** Google's own reasons, from google.api.ErrorReason. They are matched as text: the answer may be cut short. */
internal fun googleFailure(status: Int, body: String): ApiException {
    val problem = GOOGLE_KEY_PROBLEMS.firstNotNullOfOrNull { (reason, problem) -> problem.takeIf { reason in body } }
    return when {
        status == 429 && DAILY_LIMIT.containsMatchIn(body) -> ApiException.QuotaExhausted(MapProvider.GOOGLE)
        status == 429 -> ApiException.RateLimited()
        status in KEY_REFUSAL_STATUSES && problem != null -> ApiException.KeyRejected(KeyService.GOOGLE, problem)
        status == 401 || status == 403 -> ApiException.KeyRejected(KeyService.GOOGLE, KeyProblem.INVALID)
        else -> ApiException.UpstreamUnavailable()
    }
}

private val KEY_REFUSAL_STATUSES = setOf(400, 401, 403)
private val DAILY_LIMIT = Regex("per ?day", RegexOption.IGNORE_CASE)
private val GOOGLE_KEY_PROBLEMS = listOf(
    "BILLING_DISABLED" to KeyProblem.BILLING,
    "SERVICE_DISABLED" to KeyProblem.NOT_ENABLED,
    "API_KEY_SERVICE_BLOCKED" to KeyProblem.NOT_ENABLED,
    "API_KEY_ANDROID_APP_BLOCKED" to KeyProblem.RESTRICTED,
    "API_KEY_IOS_APP_BLOCKED" to KeyProblem.RESTRICTED,
    "API_KEY_HTTP_REFERRER_BLOCKED" to KeyProblem.RESTRICTED,
    "API_KEY_IP_ADDRESS_BLOCKED" to KeyProblem.RESTRICTED,
    "API_KEY_INVALID" to KeyProblem.INVALID,
)

private fun matrixBody(mode: TravelMode, coordinates: List<GeoPoint>): JsonObject = buildJsonObject {
    val places = JsonArray(coordinates.map { point -> buildJsonObject { put("waypoint", point.waypoint()) } })
    put("origins", places)
    put("destinations", places)
    put("travelMode", mode.wireName)
    putLanguageAndUnits()
    if (mode == TravelMode.DRIVE) put("routingPreference", "TRAFFIC_UNAWARE")
}

private fun routeBody(query: RouteQuery): JsonObject = buildJsonObject {
    put("origin", query.locations.first().waypoint())
    put("destination", query.locations.last().waypoint())
    put("travelMode", query.mode.wireName)
    put("computeAlternativeRoutes", false)
    putLanguageAndUnits()
    if (query.mode == TravelMode.TRANSIT) {
        putTransitChoices(query)
    } else {
        put("intermediates", JsonArray(query.locations.drop(1).dropLast(1).map { it.waypoint() }))
    }
    if (query.mode == TravelMode.DRIVE) {
        put("routingPreference", "TRAFFIC_UNAWARE")
        putJsonObject("routeModifiers") {
            put("avoidTolls", false)
            put("avoidHighways", false)
            put("avoidFerries", false)
        }
    }
}

private fun JsonObjectBuilder.putTransitChoices(query: RouteQuery) {
    query.departureTime?.let { put("departureTime", it) }
    query.arrivalTime?.let { put("arrivalTime", it) }
    val preference = query.routingPreference.takeUnless { it == TransitRoutingPreference.RECOMMENDED }
    if (preference == null && query.travelModes.isEmpty()) return
    putJsonObject("transitPreferences") {
        preference?.let { put("routingPreference", it.name) }
        if (query.travelModes.isNotEmpty()) {
            put("allowedTravelModes", JsonArray(query.travelModes.map { JsonPrimitive(it.name) }))
        }
    }
}

private fun JsonObjectBuilder.putLanguageAndUnits() {
    put("languageCode", "zh-CN")
    put("units", "METRIC")
}

private fun GeoPoint.waypoint(): JsonObject = buildJsonObject {
    putJsonObject("location") {
        putJsonObject("latLng") {
            put("latitude", latitude)
            put("longitude", longitude)
        }
    }
}
