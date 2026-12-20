package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** What is asked of a provider for one route. */
internal data class RouteQuery(
    val mode: TravelMode,
    val locations: List<GeoPoint>,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val routingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val travelModes: List<TransitTravelMode> = emptyList(),
)

/** A route as a provider gave it, with every shape in WGS-84. */
internal data class ProviderRoute(
    val distanceMeters: Double,
    val durationSeconds: Double,
    val encodedPolyline: String?,
    val legs: List<BackendRouteLeg>,
)

/** The names Google gives the ways to travel, which the routing models use for every provider. */
internal val TravelMode.wireName: String
    get() = when (this) {
        TravelMode.DRIVE -> "DRIVE"
        TravelMode.BIKE -> "BICYCLE"
        TravelMode.WALK -> "WALK"
        TravelMode.TRANSIT -> "TRANSIT"
    }

/** An answer in a shape this app does not know is the provider's failure, not a missing route. */
internal fun unexpectedAnswer(): ApiException = ApiException.UpstreamUnavailable()

internal fun JsonElement?.requireObject(): JsonObject = this as? JsonObject ?: throw unexpectedAnswer()

internal fun JsonElement?.objectOrNull(): JsonObject? = this as? JsonObject

internal fun JsonElement?.requireArray(): JsonArray = this as? JsonArray ?: throw unexpectedAnswer()

internal fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A JSON number that is not negative; anything else, such as a number in quotes, is null. */
internal fun JsonElement?.amountOrNull(): Double? = (this as? JsonPrimitive)
    ?.takeIf { !it.isString && it !is JsonNull }
    ?.doubleOrNull
    ?.takeIf { it.isFinite() && it >= 0.0 }

internal fun JsonElement?.requireAmount(): Double = amountOrNull() ?: throw unexpectedAnswer()

internal fun JsonElement?.countOrNull(): Int? = amountOrNull()
    ?.takeIf { it % 1.0 == 0.0 && it <= Int.MAX_VALUE }
    ?.toInt()

/** The first of [names] that has a value. */
internal fun JsonObject.firstOf(vararg names: String): JsonElement? =
    names.firstNotNullOfOrNull { name -> get(name)?.takeUnless { it is JsonNull } }

/** Text fit to show: trimmed, not empty, not endless and without control characters. */
internal fun JsonElement?.labelOrNull(maximumLength: Int = MAX_LABEL_LENGTH): String? = stringOrNull()
    ?.trim()
    ?.takeIf { text -> text.isNotEmpty() && text.length <= maximumLength && text.none(Char::isISOControl) }

private const val MAX_LABEL_LENGTH = 256
