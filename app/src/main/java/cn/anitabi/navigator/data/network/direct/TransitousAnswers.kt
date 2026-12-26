package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.PolylineDecoder
import cn.anitabi.navigator.core.routing.PolylineEncoder
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal data class Itinerary(
    val legs: List<JsonObject>,
    val durationSeconds: Double,
    val transfers: Int,
    val walkingSeconds: Double,
    val start: Instant,
    val end: Instant,
)

/**
 * One itinerary that really uses public transport and runs as scheduled, or null when there is
 * none. A plan to walk all the way is never passed off as a ride.
 */
internal fun chooseItinerary(answer: JsonObject, query: RouteQuery): Itinerary? =
    answer["itineraries"].requireArray().map(::itinerary)
        .filter { plan -> plan.legs.any { !it.isOnStreet() } && plan.legs.none { it.isCancelled() } }
        .minWithOrNull(query.itineraryOrder())

private fun RouteQuery.itineraryOrder(): Comparator<Itinerary> {
    val preferred: Comparator<Itinerary> = when (routingPreference) {
        TransitRoutingPreference.FEWER_TRANSFERS -> compareBy { it.transfers }
        TransitRoutingPreference.LESS_WALKING -> compareBy { it.walkingSeconds }
        TransitRoutingPreference.RECOMMENDED -> Comparator { _, _ -> 0 }
    }
    val byTime = if (arrivalTime == null) preferred.thenBy { it.end } else preferred.thenByDescending { it.start }
    return byTime.thenBy { it.durationSeconds }
}

private fun itinerary(value: JsonElement): Itinerary {
    val plan = value.requireObject()
    val legs = plan["legs"].requireArray().map { it.requireObject() }
    if (legs.isEmpty()) throw unexpectedAnswer()
    return Itinerary(
        legs = legs,
        durationSeconds = plan["duration"].requireAmount(),
        transfers = plan["transfers"].countOrNull() ?: 0,
        walkingSeconds = legs.filter { it.isOnStreet() }.sumOf { it["duration"].amountOrNull() ?: 0.0 },
        start = plan["startTime"].stringOrNull()?.toInstantOrNull() ?: throw unexpectedAnswer(),
        end = plan["endTime"].stringOrNull()?.toInstantOrNull() ?: throw unexpectedAnswer(),
    )
}

internal fun readItinerary(itinerary: Itinerary): ProviderRoute {
    val shaped = itinerary.legs.map(::readLeg)
    val steps = shaped.map { (step, _) -> step }
    val shape = shaped.flatMap { (_, points) -> points }.encodedOrNull()
    val distance = steps.sumOf(BackendRouteStep::distanceMeters)
    return ProviderRoute(
        distanceMeters = distance,
        durationSeconds = itinerary.durationSeconds,
        encodedPolyline = shape,
        legs = listOf(BackendRouteLeg(distance, itinerary.durationSeconds, shape, steps)),
    )
}

private fun readLeg(leg: JsonObject): Pair<BackendRouteStep, List<GeoPoint>> {
    val shape = leg["legGeometry"].requireObject().points()
    val destination = leg["to"].requireObject()
    val durationSeconds = leg["duration"].requireAmount()
    val onStreet = leg.isOnStreet()
    val stops = if (onStreet) null else leg.stopsInsteadOfShape(shape, durationSeconds)
    val points = stops ?: shape
    val step = BackendRouteStep(
        travelMode = (if (onStreet) TravelMode.WALK else TravelMode.TRANSIT).wireName,
        distanceMeters = stops?.lengthMeters() ?: leg["distance"].amountOrNull() ?: points.lengthMeters(),
        durationSeconds = durationSeconds,
        encodedPolyline = points.encodedOrNull(),
        instruction = if (onStreet) destination.stopNameOrNull()?.let { "步行至$it" } else null,
        transit = if (onStreet) null else readRide(leg, leg["from"].requireObject(), destination),
    )
    return step to points
}

private fun readRide(leg: JsonObject, from: JsonObject, to: JsonObject): BackendTransitDetails {
    val shortName = (leg["routeShortName"].labelOrNull() ?: leg["displayName"].labelOrNull())
        ?.takeUnless(LONG_NUMERIC_ID::matches)
    return BackendTransitDetails(
        departureStop = from["name"].labelOrNull(),
        arrivalStop = to["name"].labelOrNull(),
        departureTime = from["departure"].timeTextOrNull(),
        arrivalTime = to["arrival"].timeTextOrNull(),
        departureTimeZone = from["tz"].labelOrNull(),
        arrivalTimeZone = to["tz"].labelOrNull(),
        lineName = leg["routeLongName"].labelOrNull() ?: shortName ?: leg["tripShortName"].labelOrNull(),
        lineShortName = shortName,
        lineColor = leg["routeColor"].labelOrNull(),
        lineTextColor = leg["routeTextColor"].labelOrNull(),
        headsign = leg["headsign"].labelOrNull(),
        vehicleName = leg["agencyName"].labelOrNull(),
        vehicleType = leg["mode"].stringOrNull()?.let(::motisVehicleType),
        stopCount = (leg["intermediateStops"] as? JsonArray).orEmpty().size + 1,
    )
}

/** Some lines carry a database number where their short name should be. */
private val LONG_NUMERIC_ID = Regex("""\d{5,}""")

private fun motisVehicleType(mode: String): String? = when (mode) {
    "SUBWAY", "METRO" -> "SUBWAY"
    "TRAM" -> "TRAM"
    "BUS", "COACH" -> "BUS"
    "FERRY" -> "FERRY"
    "HIGHSPEED_RAIL" -> "HIGH_SPEED_TRAIN"
    "LONG_DISTANCE", "NIGHT_RAIL", "REGIONAL_FAST_RAIL", "REGIONAL_RAIL", "SUBURBAN", "RAIL" -> "RAIL"
    "FUNICULAR" -> "FUNICULAR"
    "AERIAL_LIFT" -> "GONDOLA_LIFT"
    else -> null
}

private val STREET_MODES = setOf("WALK", "BIKE", "CAR", "RENTAL", "FLEX")

private fun JsonObject.isOnStreet(): Boolean = get("mode").stringOrNull() in STREET_MODES

private fun JsonObject.isCancelled(): Boolean = (get("cancelled") as? JsonPrimitive)?.booleanOrNull == true

/** The name of the stop a walk leads to; the end of the trip is no stop. */
private fun JsonObject.stopNameOrNull(): String? =
    get("name").labelOrNull()?.takeIf { it != "END" && get("vertexType").stringOrNull() == "TRANSIT" }

private val SHAPE_PRECISIONS = 1..7

private fun JsonObject.points(): List<GeoPoint> {
    val text = get("points").stringOrNull() ?: throw unexpectedAnswer()
    val precision = get("precision").countOrNull()?.takeIf { it in SHAPE_PRECISIONS } ?: throw unexpectedAnswer()
    return runCatching { PolylineDecoder.decode(text, precision) }.getOrElse { throw unexpectedAnswer() }
}

private fun List<GeoPoint>.lengthMeters(): Double = pathMeters().roundToLong().toDouble()

private fun List<GeoPoint>.encodedOrNull(): String? = takeIf { it.size >= 2 }?.let { PolylineEncoder.encode(it) }

private fun JsonElement?.timeTextOrNull(): String? = stringOrNull()?.takeIf { it.toInstantOrNull() != null }

internal fun String.toInstantOrNull(): Instant? = runCatching { OffsetDateTime.parse(this).toInstant() }.getOrNull()
