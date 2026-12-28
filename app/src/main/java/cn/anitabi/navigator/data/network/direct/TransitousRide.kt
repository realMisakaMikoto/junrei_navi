package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitNotice
import cn.anitabi.navigator.data.network.backend.BackendTransitStop
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

private const val MAX_NOTICES = 4
private const val MAX_NOTICE_LENGTH = 1_500
private const val MAX_LATER_DEPARTURES = 3

/** What is told about a ride: its line, its stops with their times and platforms, and any disruption. */
internal fun readRide(leg: JsonObject, otherRides: List<JsonObject>): BackendTransitDetails {
    val from = leg["from"].requireObject()
    val to = leg["to"].requireObject()
    val shortName = (leg["routeShortName"].labelOrNull() ?: leg["displayName"].labelOrNull())
        ?.takeUnless(LONG_NUMERIC_ID::matches)
    // Without live data the planned times are the expected ones, and nothing more is known.
    val isFollowed = (leg["realTime"] as? JsonPrimitive)?.booleanOrNull == true
    val between = (leg["intermediateStops"] as? JsonArray).orEmpty()
    return BackendTransitDetails(
        departureStop = from["name"].labelOrNull(),
        arrivalStop = to["name"].labelOrNull(),
        departureTime = from["departure"].timeTextOrNull(),
        arrivalTime = to["arrival"].timeTextOrNull(),
        scheduledDepartureTime = from["scheduledDeparture"].timeTextOrNull().takeIf { isFollowed },
        scheduledArrivalTime = to["scheduledArrival"].timeTextOrNull().takeIf { isFollowed },
        realtime = isFollowed,
        departurePlatform = from.platformOrNull(),
        arrivalPlatform = to.platformOrNull(),
        departureTimeZone = from["tz"].labelOrNull(),
        arrivalTimeZone = to["tz"].labelOrNull(),
        lineName = leg["routeLongName"].labelOrNull() ?: shortName ?: leg["tripShortName"].labelOrNull(),
        lineShortName = shortName,
        lineColor = leg["routeColor"].labelOrNull(),
        lineTextColor = leg["routeTextColor"].labelOrNull(),
        headsign = leg["headsign"].labelOrNull(),
        vehicleName = leg["agencyName"].labelOrNull(),
        vehicleType = leg["mode"].stringOrNull()?.let(::motisVehicleType),
        stopCount = between.size + 1,
        stops = between.mapNotNull { it.objectOrNull()?.stopOrNull(isFollowed) },
        notices = (leg["alerts"] as? JsonArray).orEmpty().mapNotNull { it.objectOrNull()?.noticeOrNull() }.take(MAX_NOTICES),
        laterDepartures = laterDepartures(leg, otherRides),
    )
}

private fun JsonObject.stopOrNull(isFollowed: Boolean): BackendTransitStop? {
    val name = get("name").labelOrNull() ?: return null
    return BackendTransitStop(
        name = name,
        coordinate = stopPlaceOrNull(),
        arrivalTime = get("arrival").timeTextOrNull(),
        departureTime = get("departure").timeTextOrNull(),
        scheduledArrivalTime = get("scheduledArrival").timeTextOrNull().takeIf { isFollowed },
        scheduledDepartureTime = get("scheduledDeparture").timeTextOrNull().takeIf { isFollowed },
        platform = platformOrNull(),
    )
}

/** The platform of today where it is told, and otherwise the usual one. */
private fun JsonObject.platformOrNull(): String? = get("track").labelOrNull() ?: get("scheduledTrack").labelOrNull()

private fun JsonObject.noticeOrNull(): BackendTransitNotice? {
    val title = get("headerText").labelOrNull() ?: return null
    val text = get("descriptionText").stringOrNull()?.let(::tidyLines)?.takeIf { it.isNotEmpty() && it != title }
    return BackendTransitNotice(title, text)
}

/** Several lines stay several lines, without what else a text can hold that nobody sees. */
private fun tidyLines(text: String): String = text.lines()
    .joinToString("\n") { line -> line.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim() }
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()
    .take(MAX_NOTICE_LENGTH)

/** When the user could still go the same way: later rides of the line between the same two stops. */
private fun laterDepartures(leg: JsonObject, otherRides: List<JsonObject>): List<String> {
    val departure = leg.departureOrNull()?.toInstantOrNull() ?: return emptyList()
    return otherRides.filter { it.goesTheSameWayAs(leg) }
        .mapNotNull { it.departureOrNull() }
        .filter { time -> time.toInstantOrNull()?.isAfter(departure) == true }
        .distinctBy { it.toInstantOrNull() }
        .sortedBy { it.toInstantOrNull() }
        .take(MAX_LATER_DEPARTURES)
}

private fun JsonObject.departureOrNull(): String? = get("from").objectOrNull()?.get("departure").timeTextOrNull()

private fun JsonObject.goesTheSameWayAs(other: JsonObject): Boolean = wayAndLine() == other.wayAndLine()

/** Trains of one line can have names of their own, but all of them its colour. */
private fun JsonObject.wayAndLine(): List<String?> = listOf(
    get("from").objectOrNull()?.get("name").labelOrNull(),
    get("to").objectOrNull()?.get("name").labelOrNull(),
    get("agencyName").labelOrNull(),
    get("routeColor").labelOrNull() ?: get("routeLongName").labelOrNull() ?: get("routeShortName").labelOrNull(),
)

private fun JsonElement?.timeTextOrNull(): String? = stringOrNull()?.takeIf { it.toInstantOrNull() != null }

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
