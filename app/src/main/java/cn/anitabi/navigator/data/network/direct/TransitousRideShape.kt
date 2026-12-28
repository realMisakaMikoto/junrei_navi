package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Transitous sometimes gives a ride a shape far longer than the line: in December 2026 a two-minute
 * hop between neighbouring Tokyo stations 803 m apart came with a 13.7 km loop. Broken shapes seen
 * on Japanese lines were 2.6 to 17 times the stops joined in order; the longest real ones, a fast
 * train on a curve and a mountain railway with switchbacks, about 1.5 times. The official server
 * (backend/src/transitous/ride-shape.ts) decides the same way.
 */
private const val SUSPECT_LENGTH_RATIO = 2.0

/**
 * Lines that really are twice as long as their stops, such as switchbacks, spirals and hairpin
 * roads, run slower than this on average; the broken shapes would have needed 48 to 411 km/h.
 */
private const val WINDING_SPEED_LIMIT_METERS_PER_SECOND = 40.0 / 3.6

/**
 * The stops of this ride joined in order, when its own [shape] is too long to be the way it went in
 * [durationSeconds]. Null keeps the shape, as it does when a stop has no place.
 */
internal fun JsonObject.stopsInsteadOfShape(shape: List<GeoPoint>, durationSeconds: Double): List<GeoPoint>? {
    val stops = rideStops() ?: return null
    val stopsMeters = stops.pathMeters()
    val shapeMeters = shape.pathMeters()
    val isFarLonger = stopsMeters > 0.0 && shapeMeters > stopsMeters * SUSPECT_LENGTH_RATIO
    val isTooFast = shapeMeters > durationSeconds * WINDING_SPEED_LIMIT_METERS_PER_SECOND
    return stops.takeIf { isFarLonger && isTooFast }
}

internal fun List<GeoPoint>.pathMeters(): Double = zipWithNext(::groundMeters).sum()

/**
 * The official server's straight-line distance (backend/src/geo/distance.ts), with its Earth radius,
 * so that a ride near the limits is judged and measured the same way on both.
 */
private fun groundMeters(from: GeoPoint, to: GeoPoint): Double {
    val latitudeDelta = Math.toRadians(to.latitude - from.latitude)
    val longitudeDelta = Math.toRadians(to.longitude - from.longitude)
    val h = sin(latitudeDelta / 2).let { it * it } +
        cos(Math.toRadians(from.latitude)) * cos(Math.toRadians(to.latitude)) * sin(longitudeDelta / 2).let { it * it }
    return 2 * EARTH_RADIUS_METERS * asin(min(1.0, sqrt(h)))
}

private const val EARTH_RADIUS_METERS = 6_371_008.8

private fun JsonObject.rideStops(): List<GeoPoint>? {
    val intermediate = when (val value = get("intermediateStops")) {
        null, JsonNull -> emptyList()
        is JsonArray -> value
        else -> return null
    }
    return (listOf(get("from")) + intermediate + listOf(get("to"))).map { it.stopPlaceOrNull() ?: return null }
}

internal fun JsonElement?.stopPlaceOrNull(): GeoPoint? {
    val stop = objectOrNull() ?: return null
    val latitude = stop["lat"].degreesOrNull(MAX_LATITUDE) ?: return null
    val longitude = stop["lon"].degreesOrNull(MAX_LONGITUDE) ?: return null
    return GeoPoint(latitude, longitude)
}

private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0

/** A JSON number of degrees within ±[limit]; a number in quotes is null, as in [amountOrNull]. */
private fun JsonElement?.degreesOrNull(limit: Double): Double? = (this as? JsonPrimitive)
    ?.takeIf { !it.isString && it !is JsonNull }
    ?.doubleOrNull
    ?.takeIf { it.isFinite() && abs(it) <= limit }
