package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendMatrixElement
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

private const val AMAP_DISTANCE_PATH = "v3/distance"
private const val DRIVING_DISTANCE = "1"
private const val WALKING_DISTANCE = "3"

/** AMap measures walks up to 5 km only; the margin keeps a pair near the limit out of a failing call. */
private const val MAX_MEASURED_WALK_METERS = 4_500.0

/** How much longer streets are than the straight line, where AMap gives no length. */
private const val DETOUR_FACTOR = 1.3
private const val WALKING_METERS_PER_SECOND = 1.25
private const val RIDING_METERS_PER_SECOND = 4.2

internal typealias AmapCall = suspend (path: String, parameters: Map<String, String>) -> JsonObject

private data class Stretch(val distanceMeters: Double, val durationSeconds: Double)

/** One distance call per destination, because AMap measures many origins to one destination. */
internal suspend fun amapDrivingMatrix(coordinates: List<GeoPoint>, call: AmapCall): List<BackendMatrixElement> {
    val columns = coordinates.indices.toList().mapTogether { destination ->
        val origins = coordinates.indices.filter { it != destination }
        val results = distanceColumn(coordinates, origins, destination, DRIVING_DISTANCE, call)
        origins.mapIndexed { position, origin -> drivingElement(origin, destination, results[position].requireObject()) }
    }
    return inMatrixOrder(coordinates.size, columns.flatten())
}

/**
 * Walks and rides are only compared here to put the stops in order, so each pair is measured once
 * for both directions, and a pair AMap gives no length for gets an estimate instead of a call.
 */
internal suspend fun amapOnFootMatrix(
    coordinates: List<GeoPoint>,
    mode: TravelMode,
    call: AmapCall,
): List<BackendMatrixElement> {
    val columns = coordinates.indices.drop(1).mapTogether { destination ->
        val origins = (0 until destination).toList()
        val measured = measuredWalks(coordinates, origins, destination, call)
        origins.flatMap { origin ->
            val stretch = onFootStretch(coordinates[origin], coordinates[destination], mode, measured[origin])
            listOf(element(origin, destination, stretch), element(destination, origin, stretch))
        }
    }
    return inMatrixOrder(coordinates.size, columns.flatten())
}

private suspend fun measuredWalks(
    coordinates: List<GeoPoint>,
    origins: List<Int>,
    destination: Int,
    call: AmapCall,
): Map<Int, JsonObject> {
    val near = origins.filter {
        TourOptimizer.haversineMeters(coordinates[it], coordinates[destination]) <= MAX_MEASURED_WALK_METERS
    }
    if (near.isEmpty()) return emptyMap()
    return try {
        val results = distanceColumn(coordinates, near, destination, WALKING_DISTANCE, call)
        near.withIndex().associate { (position, origin) -> origin to results[position].requireObject() }
    } catch (_: ApiException.NoRoute) {
        emptyMap()
    }
}

private fun onFootStretch(origin: GeoPoint, destination: GeoPoint, mode: TravelMode, measured: JsonObject?): Stretch {
    val measuredMeters = measured?.get("distance").amapMeasuredOrNull()
        ?: return stretchAtPace(TourOptimizer.haversineMeters(origin, destination) * DETOUR_FACTOR, mode)
    val measuredSeconds = measured?.get("duration").amapMeasuredOrNull().takeIf { mode == TravelMode.WALK }
    return measuredSeconds?.let { Stretch(measuredMeters, it) } ?: stretchAtPace(measuredMeters, mode)
}

private fun stretchAtPace(meters: Double, mode: TravelMode): Stretch {
    val pace = if (mode == TravelMode.WALK) WALKING_METERS_PER_SECOND else RIDING_METERS_PER_SECOND
    return Stretch(meters.roundToLong().toDouble(), (meters / pace).roundToLong().toDouble())
}

private fun drivingElement(origin: Int, destination: Int, result: JsonObject): BackendMatrixElement {
    val distance = result["distance"].amapAmountOrNull()
    val duration = result["duration"].amapAmountOrNull()
    if (distance == null && duration == null) return BackendMatrixElement(origin, destination, "UNREACHABLE")
    if (distance == null || duration == null) throw unexpectedAnswer()
    return element(origin, destination, Stretch(distance, duration))
}

private fun element(origin: Int, destination: Int, stretch: Stretch) =
    BackendMatrixElement(origin, destination, "OK", stretch.distanceMeters, stretch.durationSeconds)

private suspend fun distanceColumn(
    coordinates: List<GeoPoint>,
    origins: List<Int>,
    destination: Int,
    type: String,
    call: AmapCall,
): List<JsonElement> {
    val payload = call(
        AMAP_DISTANCE_PATH,
        mapOf(
            "origins" to origins.joinToString("|") { coordinates[it].amapPair() },
            "destination" to coordinates[destination].amapPair(),
            "type" to type,
        ),
    )
    return payload["results"].requireArray().takeIf { it.size == origins.size } ?: throw unexpectedAnswer()
}

private fun inMatrixOrder(size: Int, measured: List<BackendMatrixElement>): List<BackendMatrixElement> {
    val byPair = measured.associateBy { it.originIndex to it.destinationIndex }
    return List(size * size) { position ->
        val origin = position / size
        val destination = position % size
        if (origin == destination) {
            element(origin, destination, Stretch(0.0, 0.0))
        } else {
            byPair[origin to destination] ?: throw unexpectedAnswer()
        }
    }
}
