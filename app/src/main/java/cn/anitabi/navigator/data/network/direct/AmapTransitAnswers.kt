package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitNotice
import cn.anitabi.navigator.data.network.backend.BackendTransitStop
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

private const val CHINA_ZONE = "Asia/Shanghai"
private val CHINA_OFFSET = ZoneOffset.ofHours(8)
private const val MAX_STOPS = 200
private const val MAX_TYPE_LENGTH = 128
private const val MAX_GATE_LENGTH = 64
private const val MAX_NOTICE_LENGTH = 300

/** What AMap says when the last ride may have left, and when none runs at that hour. */
private val HOURS_WARNINGS = mapOf("1" to "可能错过末班车", "2" to "不在运营时间内")
private val TRAIN_KIND = Regex("""字头的(.{1,8}?)(?:火车)?$""")
private val TRAIN_ENDS = Regex("""-([^()（）-]+)[)）]$""")
private val LINE_ENDS = Regex("""[(（][^(（]*--.*$""")
private val STATION_CLOCK = Regex("""([01]\d|2[0-3])([0-5]\d)""")
private val TRAIN_CLOCK = Regex("""([0-4]\d)([0-5]\d)""")
private val STOPS_BETWEEN = Regex("""\d{1,3}""")

/** What is wrong on a line, by its id, which is the same in both interfaces of AMap, and by its name. */
internal typealias LineNotices = Map<String, BackendTransitNotice>

/** Reads the first trip of a public transport answer for the day of [departure]. A trip without any ride is no trip here. */
internal fun readAmapTransit(payload: JsonObject, departure: LocalDate, lineNotices: LineNotices = emptyMap()): ShapedLeg {
    val transits = payload["route"].requireObject()["transits"].requireArray()
    val transit = (transits.firstOrNull() ?: throw ApiException.NoRoute()).requireObject()
    val distance = transit["distance"].requireAmapAmount()
    val duration = transit["cost"].requireObject()["duration"].requireAmapAmount()
    val segments = transit["segments"].requireArray().map(JsonElement::requireObject)
    val firstTrain = segments.indexOfFirst { it["railway"].filledObjectOrNull() != null }
    val steps = segments.flatMapIndexed { index, segment ->
        // Nobody knows which train the user takes in the end, and with that when they are here.
        val isTimeKnown = firstTrain < 0 || index <= firstTrain
        readWalking(segment["walking"]) + readBus(segment["bus"], lineNotices, isTimeKnown) +
            listOfNotNull(readRailway(segment["railway"], departure), readTaxi(segment["taxi"]))
    }
    if (steps.none { it.step.travelMode == TravelMode.TRANSIT.wireName }) throw ApiException.NoRoute()
    return shapedLeg(distance, duration, steps)
}

/**
 * What is wrong on the lines of the older interface's answer, which is the only one that tells.
 * Anything that comes in another form is left out: the route does not depend on it.
 */
internal fun readLineNotices(payload: JsonObject): LineNotices =
    (payload["route"].objectOrNull()?.get("transits") as? JsonArray).orEmpty().flatMap { transit ->
        val emergency = transit.objectOrNull()?.get("emergency").objectOrNull()
        val title = emergency?.get("ldescription").labelOrNull(MAX_NOTICE_LENGTH) ?: return@flatMap emptyList()
        val notice = BackendTransitNotice(title, affectsRide = emergency?.get("linetype").stringOrNull() == "1")
        listOfNotNull(emergency?.get("busid").labelOrNull(), emergency?.get("busname").labelOrNull()).map { it to notice }
    }.toMap()

private fun readWalking(value: JsonElement?): List<ShapedStep> {
    val walking = value.filledObjectOrNull() ?: return emptyList()
    val duration = walking.duration()
    val steps = (walking["steps"] as? JsonArray).orEmpty()
    if (steps.isNotEmpty()) return steps.map { readRoadStep(it, TravelMode.WALK) }.withSharedDuration(duration)
    val distance = walking["distance"].amapAmountOrNull() ?: 0.0
    if (distance == 0.0 && duration == 0.0) return emptyList()
    return listOf(shapedStep(TravelMode.WALK, distance, duration, polyline = null))
}

/** AMap says how long a walk takes, but not its steps: each gets as much of it as it has of the length. */
private fun List<ShapedStep>.withSharedDuration(duration: Double): List<ShapedStep> {
    val distance = sumOf { it.step.distanceMeters }
    if (distance == 0.0 || any { it.step.durationSeconds > 0.0 }) return this
    return map { it.copy(step = it.step.copy(durationSeconds = (duration * it.step.distanceMeters / distance).roundToLong().toDouble())) }
}

private fun readBus(value: JsonElement?, lineNotices: LineNotices, isTimeKnown: Boolean): List<ShapedStep> {
    val bus = value.filledObjectOrNull() ?: return emptyList()
    return bus["buslines"].requireArray().map { lineValue ->
        val line = lineValue.requireObject()
        val stops = line["via_stops"].stopsBetween { null }
        val between = line["via_num"].stringOrNull()?.takeIf(STOPS_BETWEEN::matches)?.toInt()
        val transit = BackendTransitDetails(
            departureStop = line.firstOf("departure_stop", "start_stop").stopName(),
            arrivalStop = line.firstOf("arrival_stop", "end_stop").stopName(),
            departureEntrance = line["departure_stop"].gateName("entrance"),
            arrivalExit = line["arrival_stop"].gateName("exit"),
            lineName = line["name"].labelOrNull(),
            vehicleType = line["type"].labelOrNull(MAX_TYPE_LENGTH)?.let(::amapVehicleType),
            stopCount = between?.plus(1) ?: stops.rideLength(),
            stops = stops,
            notices = listOfNotNull(line.hoursWarning()?.takeIf { isTimeKnown }, line.noticeIn(lineNotices)),
            firstDeparture = line["station_start_time"].stationClock(),
            lastDeparture = line["station_end_time"].stationClock(),
        )
        readRide(line, line.duration(), transit)
    }
}

/**
 * AMap takes any train of the day as its example, whatever time was asked for. So its times stand
 * where the timetable has them, and not where a ride is expected.
 */
private fun readRailway(value: JsonElement?, day: LocalDate): ShapedStep? {
    val railway = value.filledObjectOrNull() ?: return null
    val duration = (railway.firstOf("duration") ?: railway.costDuration() ?: railway["time"]).amapAmountOrNull() ?: 0.0
    val leaves = railway["departure_stop"].objectOrNull()?.get("time").trainTime(day)
    val arrives = leaves?.takeIf { duration > 0.0 }?.plusSeconds(duration.roundToLong())
    val stops = railway["via_stops"].stopsBetween { stop ->
        val time = stop["time"].trainTime(day)
        if (time == null || leaves == null) null else if (time.isBefore(leaves)) time.plusDays(1) else time
    }
    val transit = BackendTransitDetails(
        departureStop = railway["departure_stop"].stopName(),
        arrivalStop = railway["arrival_stop"].stopName(),
        lineName = railway["trip"].labelOrNull(),
        vehicleType = "TRAIN",
        service = railway["type"].labelOrNull()?.let(TRAIN_KIND::find)?.groupValues?.get(1),
        headsign = railway["name"].labelOrNull()?.let(TRAIN_ENDS::find)?.groupValues?.get(1),
        stopCount = stops.rideLength(),
        stops = stops,
        scheduledDepartureTime = leaves?.takeIf { arrives != null }?.inWireForm(),
        scheduledArrivalTime = arrives?.inWireForm(),
        departureTimeZone = arrives?.let { CHINA_ZONE },
        arrivalTimeZone = arrives?.let { CHINA_ZONE },
    )
    return readRide(railway, duration, transit)
}

private fun readTaxi(value: JsonElement?): ShapedStep? {
    val taxi = value.filledObjectOrNull() ?: return null
    val duration = taxi.duration().takeIf { it > 0.0 } ?: taxi["drivetime"].amapAmountOrNull() ?: 0.0
    return shapedStep(TravelMode.DRIVE, taxi["distance"].amapAmountOrNull() ?: 0.0, duration, taxi["polyline"])
}

private fun readRide(ride: JsonObject, duration: Double, transit: BackendTransitDetails): ShapedStep = shapedStep(
    mode = TravelMode.TRANSIT,
    distance = ride["distance"].amapAmountOrNull() ?: 0.0,
    duration = duration,
    polyline = ride["polyline"],
    transit = transit.takeUnless { it == BackendTransitDetails() },
)

private fun JsonObject.noticeIn(notices: LineNotices): BackendTransitNotice? =
    notices[get("id").labelOrNull()] ?: notices[get("name").labelOrNull()?.replace(LINE_ENDS, "")]

/** A line that may not run any more at that hour. */
private fun JsonObject.hoursWarning(): BackendTransitNotice? = HOURS_WARNINGS[get("bustimetag").stringOrNull()]?.let { warning ->
    BackendTransitNotice(get("bus_time_tips").labelOrNull(MAX_NOTICE_LENGTH) ?: warning, affectsRide = true)
}

/** The stops between, each with its [time]. With one of them missing the others would be counted wrongly. */
private fun JsonElement?.stopsBetween(time: (JsonObject) -> OffsetDateTime?): List<BackendTransitStop> {
    val stops = (this as? JsonArray)?.takeIf { it.size <= MAX_STOPS }.orEmpty().map { stop ->
        val name = stop.stopName() ?: return emptyList()
        val location = stop.requireObject()["location"].stringOrNull()
        BackendTransitStop(
            name = name,
            scheduledArrivalTime = time(stop.requireObject())?.inWireForm(),
            coordinate = location?.let { runCatching { cn.anitabi.navigator.core.geo.Gcj02.toWgs84(parseAmapPair(it)) }.getOrNull() },
        )
    }
    return stops
}

/** How many stops the user stays on for, the one to get off at included. */
private fun List<BackendTransitStop>.rideLength(): Int? = if (isEmpty()) null else size + 1

private fun JsonObject.duration(): Double = (firstOf("duration") ?: costDuration()).amapAmountOrNull() ?: 0.0

/** AMap leaves out what a trip does not have as an empty object, an empty list or not at all. */
private fun JsonElement?.filledObjectOrNull(): JsonObject? = objectOrNull()?.takeIf { it.isNotEmpty() }

private fun JsonElement?.stopName(): String? = objectOrNull()?.get("name").labelOrNull()

private fun JsonElement?.gateName(kind: String): String? =
    objectOrNull()?.get(kind).objectOrNull()?.get("name").labelOrNull(MAX_GATE_LENGTH)

/** "0512" as "05:12". */
private fun JsonElement?.stationClock(): String? =
    stringOrNull()?.let(STATION_CLOCK::matchEntire)?.let { (_, hour, minute) -> "$hour:$minute" }

/** "2135" on [day]; hours from 24 on belong to the next one. */
private fun JsonElement?.trainTime(day: LocalDate): OffsetDateTime? =
    stringOrNull()?.let(TRAIN_CLOCK::matchEntire)?.let { (_, hour, minute) ->
        day.atStartOfDay().atOffset(CHINA_OFFSET).plusMinutes(hour.toLong() * 60 + minute.toLong())
    }

private operator fun MatchResult.component1(): String = value
private operator fun MatchResult.component2(): String = groupValues[1]
private operator fun MatchResult.component3(): String = groupValues[2]

private fun OffsetDateTime.inWireForm(): String = format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

private fun amapVehicleType(type: String): String? = when {
    "地铁" in type -> "SUBWAY"
    // Not 电车 alone: a 无轨电车 is a bus with wires above it.
    "有轨电车" in type -> "TRAM"
    "轻轨" in type || "磁悬浮" in type -> "LIGHT_RAIL"
    "铁路" in type || "火车" in type || "高铁" in type -> "TRAIN"
    "公交" in type || "巴士" in type || "无轨电车" in type || type.contains("bus", ignoreCase = true) -> "BUS"
    else -> null
}
