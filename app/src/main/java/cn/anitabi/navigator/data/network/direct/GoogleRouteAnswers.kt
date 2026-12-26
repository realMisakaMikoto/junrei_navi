package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.backend.BackendMatrixElement
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal fun readGoogleMatrixElement(value: JsonElement): BackendMatrixElement {
    val element = value.requireObject()
    val origin = element["originIndex"].countOrNull() ?: throw unexpectedAnswer()
    val destination = element["destinationIndex"].countOrNull() ?: throw unexpectedAnswer()
    if (element["condition"].stringOrNull() != "ROUTE_EXISTS") {
        return BackendMatrixElement(origin, destination, "UNREACHABLE")
    }
    return BackendMatrixElement(
        originIndex = origin,
        destinationIndex = destination,
        status = "OK",
        // Google leaves out numbers that are zero, such as the length of no way at all.
        distanceMeters = element["distanceMeters"].amountOrNull() ?: 0.0,
        durationSeconds = element["duration"].googleSecondsOrNull() ?: throw unexpectedAnswer(),
    )
}

internal fun readGoogleRoute(value: JsonElement): ProviderRoute {
    val route = value.requireObject()
    val legs = route["legs"].requireArray().map(::readLeg)
    if (legs.isEmpty()) throw unexpectedAnswer()
    return ProviderRoute(route.distanceOrZero(), route.durationOrZero(), route.shapeOrNull(), legs)
}

private fun readLeg(value: JsonElement): BackendRouteLeg {
    val leg = value.requireObject()
    val steps = (leg["steps"] as? JsonArray).orEmpty().map(::readStep)
    return BackendRouteLeg(leg.distanceOrZero(), leg.durationOrZero(), leg.shapeOrNull(), steps)
}

private fun readStep(value: JsonElement): BackendRouteStep {
    val step = value.requireObject()
    val travelMode = step["travelMode"].stringOrNull()
        ?.takeIf { name -> TravelMode.entries.any { it.wireName == name } }
        ?: throw unexpectedAnswer()
    val navigation = step["navigationInstruction"].objectOrNull()
    return BackendRouteStep(
        travelMode = travelMode,
        distanceMeters = step["distanceMeters"].amountOrNull() ?: 0.0,
        durationSeconds = step["staticDuration"].googleSecondsOrNull() ?: 0.0,
        encodedPolyline = step.shapeOrNull(),
        instruction = navigation?.get("instructions").textOrNull(),
        maneuver = navigation?.get("maneuver").textOrNull(),
        transit = step["transitDetails"].objectOrNull()?.let(::readTransit),
    )
}

private fun readTransit(details: JsonObject): BackendTransitDetails {
    val stops = details["stopDetails"].objectOrNull()
    val line = details["transitLine"].objectOrNull()
    val vehicle = line?.get("vehicle").objectOrNull()
    val localTimes = details["localizedValues"].objectOrNull()
    return BackendTransitDetails(
        departureStop = stops.inner("departureStop", "name"),
        arrivalStop = stops.inner("arrivalStop", "name"),
        departureTime = stops?.get("departureTime").textOrNull(),
        arrivalTime = stops?.get("arrivalTime").textOrNull(),
        departureTimeZone = localTimes.inner("departureTime", "timeZone"),
        arrivalTimeZone = localTimes.inner("arrivalTime", "timeZone"),
        lineName = line?.get("name").textOrNull(),
        lineShortName = line?.get("nameShort").textOrNull(),
        lineColor = line?.get("color").textOrNull(),
        lineTextColor = line?.get("textColor").textOrNull(),
        headsign = details["headsign"].textOrNull(),
        vehicleName = vehicle.inner("name", "text"),
        vehicleType = vehicle?.get("type").textOrNull(),
        stopCount = details["stopCount"].countOrNull(),
    )
}

private fun JsonObject?.inner(outer: String, name: String): String? =
    this?.get(outer).objectOrNull()?.get(name).textOrNull()

private fun JsonElement?.textOrNull(): String? = stringOrNull()?.takeIf(String::isNotEmpty)

private fun JsonObject.shapeOrNull(): String? = inner("polyline", "encodedPolyline")

private fun JsonObject.distanceOrZero(): Double = get("distanceMeters")?.requireAmount() ?: 0.0

private fun JsonObject.durationOrZero(): Double =
    get("duration")?.let { it.googleSecondsOrNull() ?: throw unexpectedAnswer() } ?: 0.0

private val GOOGLE_SECONDS = Regex("""(\d+(?:\.\d+)?)s""")

private fun JsonElement?.googleSecondsOrNull(): Double? =
    stringOrNull()?.let(GOOGLE_SECONDS::matchEntire)?.groupValues?.get(1)?.toDoubleOrNull()
