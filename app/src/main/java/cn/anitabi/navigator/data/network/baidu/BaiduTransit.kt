package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.BaiduMeters
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.chineseLineName
import cn.anitabi.navigator.data.network.backend.BackendRouteLeg
import cn.anitabi.navigator.data.network.backend.BackendRouteStep
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitStop
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.amount
import cn.anitabi.navigator.data.network.web.array
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.entriesOrEmpty
import cn.anitabi.navigator.data.network.web.int
import cn.anitabi.navigator.data.network.web.mapLabel
import cn.anitabi.navigator.data.network.web.record
import cn.anitabi.navigator.data.network.web.text
import cn.anitabi.navigator.data.network.web.unavailable
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl

private val clock = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
private val color = Regex("#[a-fA-F0-9]{6}")

private fun JsonObject.id(field: String): String =
    this[field].text()?.takeIf { it.length in 1..128 } ?: changed()

private class Walk(stop: JsonObject) {
    val start = stop["getOff"] as? JsonObject
    val end = stop["getOn"] as? JsonObject
    private val walk = stop["walk"] as? JsonObject
    val distance = walk?.get("distance")?.amount() ?: 0.0
    val seconds = walk?.get("time")?.amount() ?: 0.0
    val exit = gate(walk?.get("sname"))
    val entrance = gate(walk?.get("ename"))
    val used = distance > 0 || seconds > 0
    var shape = if (used) compressedShape(walk?.get("geo")) else emptyList()
}

private class Ride(val data: JsonObject) {
    val id = data.id("uid")
    val from = data.id("st_uid")
    val to = data.id("ed_uid")
    val count = data["station_num"].int()?.takeIf { it in 0..10_000 } ?: changed()
    val distance = data["distance"].amount()
    val seconds = data["time"].amount()
    var shape = compressedShape(data["geo"])
}

private fun gate(entry: JsonElement?): String? {
    val value = entry.text().mapLabel(64) ?: return null
    if (value in setOf("出入口", "出口", "入口", "口")) return null
    val label = value.replace(Regex("口[入出]$"), "口").replace(Regex("(?<!出)入口$"), "口")
        .replace(Regex("\\s+口$"), "口")
    if (label.length < 2 || !label.endsWith("口")) return null
    val number = label.dropLast(1)
    return if (number.all(Char::isDigit)) "${number}号口" else label
}

private fun stationCoordinate(geo: JsonElement?): GeoPoint? = optional {
    val text = geo.text()?.takeIf { it.length <= 1024 } ?: return@optional null
    val point = if (text.startsWith("1|")) {
        val pair = text.substringAfter('|').substringAfter('|', "").substringBefore(';').split(',')
        if (pair.size != 2) return@optional null
        BaiduMeters(pair.first().toDouble(), pair.last().toDouble())
    } else compressedPoint(geo) ?: return@optional null
    if (point.x == 0.0 && point.y == 0.0) null else Bd09.unproject(point)
}

private fun vehicle(ride: Ride, line: String?): String {
    val name = chineseLineName(ride.data["name"].text() ?: line.orEmpty()).line.orEmpty()
    val rail = ride.data["type"].int() == 1
    return when {
        !rail && Regex("^地铁(?:公交)?接驳").containsMatchIn(name) -> "BUS"
        "有轨电车" in name -> "TRAM"
        Regex("轻轨|磁悬浮|磁浮").containsMatchIn(name) -> "LIGHT_RAIL"
        rail || "地铁" in name -> "SUBWAY"
        Regex("铁路|火车|高铁").containsMatchIn(name) -> "TRAIN"
        Regex("轮渡|渡轮").containsMatchIn(name) -> "FERRY"
        else -> "BUS"
    }
}

private fun details(ride: Ride, board: Walk, alight: Walk, line: JsonObject?): BackendTransitDetails {
    val stations = line?.get("stations").entriesOrEmpty().take(250).mapNotNull { it as? JsonObject }
    // Match both ends at their stated separation. A loop may use the same station twice.
    val start = stations.indices.singleOrNull { i ->
        stations[i]["uid"].text() == ride.from && stations.getOrNull(i + ride.count)?.get("uid").text() == ride.to
    }
    val intermediate = if (start == null) emptyList() else (start + 1 until start + ride.count).mapNotNull { i ->
        val station = stations[i]
        station["name"].text().mapLabel()?.let { BackendTransitStop(it, coordinate = stationCoordinate(station["geo"])) }
    }
    val name = line?.get("name").text().mapLabel() ?: ride.data["name"].text().mapLabel()
    val vehicle = vehicle(ride, name)
    val showGates = vehicle == "SUBWAY" || vehicle == "LIGHT_RAIL"
    fun serviceTime(key: String) = listOf(ride.data[key], line?.get(key)).mapNotNull { it.text() }.firstOrNull(clock::matches)
    val lineColor = listOfNotNull(line, ride.data).mapNotNull { (it["lineColor"] ?: it["line_color"]).text() }
        .firstOrNull(color::matches)
    return BackendTransitDetails(
        departureStop = board.end?.get("name").text().mapLabel() ?: changed(),
        arrivalStop = alight.start?.get("name").text().mapLabel() ?: changed(),
        departureEntrance = board.entrance.takeIf { showGates },
        arrivalExit = alight.exit.takeIf { showGates },
        headsign = ride.data["last_station"].text().mapLabel() ?: stations.lastOrNull()?.get("name").text().mapLabel(),
        lineName = name, lineColor = lineColor, vehicleType = vehicle, stopCount = ride.count,
        stops = intermediate, firstDeparture = serviceTime("startTime"), lastDeparture = serviceTime("endTime"),
    )
}

private fun checkTotals(ext: JsonObject, walks: List<Walk>, rides: List<Ride>) {
    fun matches(value: Double, field: String, margin: Double) {
        val expected = ext[field].amount()
        if (abs(value - expected) > max(margin, expected * 0.02) + 1e-9) changed()
    }
    val seconds = ext["time"].amount()
    matches(walks.sumOf { it.seconds }, "walk_time", 5.0)
    matches(walks.sumOf { it.distance }, "walk_distance", 10.0)
    matches(walks.sumOf { it.distance } + rides.sumOf { it.distance }, "distance", 10.0)
    if (walks.sumOf { it.seconds } + rides.sumOf { it.seconds } > seconds + 1) changed()
    val departure = ext["depart_time"].text()
    val arrival = ext["arrive_time"].text()
    if (departure != null && arrival != null) {
        val duration = try {
            Duration.between(LocalDateTime.parse(departure), LocalDateTime.parse(arrival)).seconds
        } catch (_: DateTimeParseException) {
            changed()
        }
        if (duration < 0 || abs(duration - seconds) > max(5.0, seconds * 0.01)) changed()
    }
}

internal suspend fun transitLeg(
    answer: BaiduAnswer,
    from: GeoPoint,
    to: GeoPoint,
    fetch: suspend (HttpUrl) -> BaiduAnswer,
): BaiduLeg {
    if (answer.type == 48) unavailable()
    if (answer.type != 14) changed()
    val plans = answer.content.entriesOrEmpty()
    if (answer.total == 0 || answer.content is kotlinx.serialization.json.JsonArray && plans.isEmpty()) {
        throw MapFailure(MapFailure.Kind.NO_ROUTE)
    }
    val lines = mutableMapOf<String, JsonObject?>()
    var shapeFailure: MapFailure? = null
    for (plan in plans.take(12)) {
        // If the shape service is down, another plan in the same answer may already include its path.
        val result = try {
            optional { buildLeg(plan.record(), answer.city, from, to, lines, fetch, shapeFailure == null) }
        } catch (failure: MapFailure) {
            if (failure.kind == MapFailure.Kind.CHECK) throw failure
            shapeFailure = failure
            null
        }
        if (result != null) return result
    }
    throw shapeFailure ?: MapFailure()
}

private suspend fun buildLeg(
    plan: JsonObject,
    city: String,
    from: GeoPoint,
    to: GeoPoint,
    lines: MutableMap<String, JsonObject?>,
    fetch: suspend (HttpUrl) -> BaiduAnswer,
    mayFetchShape: Boolean,
): BaiduLeg {
    val ext = plan["exts"].array().firstOrNull().record()
    val rawStops = plan["stops"].array().firstOrNull().array()
    if (rawStops.size !in 2..13) changed()
    val walks = rawStops.map { Walk(it.record()) }
    val rides = plan["lines"].array().firstOrNull().array().filterIsInstance<JsonObject>()
    if (rides.size != walks.size - 1) changed()
    val trips = rides.map(::Ride)
    checkTotals(ext, walks, trips)
    if (trips.any { it.shape == null } || walks.any { it.shape == null }) {
        if (!mayFetchShape) changed()
        val left = compressedPoint(walks.first().start?.get("geo")) ?: Bd09.project(from)
        val right = compressedPoint(walks.last().end?.get("geo")) ?: Bd09.project(to)
        val parts = fetch(baiduShapes(city, left, right, trips.flatMap { listOf(it.from, it.to) })).content.record()
        val paths = parts["line"].entriesOrEmpty().map { it as? JsonObject }
        trips.forEachIndexed { i, ride ->
            if (ride.shape == null) {
                val part = paths.firstOrNull { it?.get("uid").text() == ride.id }
                    ?: paths.getOrNull(i)?.takeIf { it["uid"] == null }
                ride.shape = compressedShape(part?.get("geo"))
            }
        }
        val connectors = parts["walk"].entriesOrEmpty()
        walks.forEachIndexed { i, walk ->
            if (walk.shape == null) walk.shape = compressedShape((connectors.getOrNull(i) as? JsonObject)?.get("geo"))
        }
    }
    trips.forEach { checkLength(it.shape ?: changed(), it.distance) }
    walks.filter { it.used }.forEach { checkLength(it.shape ?: changed(), it.distance, 500) }
    val path = mergeShapes(buildList {
        for ((index, walk) in walks.withIndex()) {
            if (walk.used) add(walk.shape ?: changed())
            trips.getOrNull(index)?.let { add(it.shape ?: changed()) }
        }
    })
    checkLength(path, ext["distance"].amount(), 500)
    val steps = mutableListOf<BackendRouteStep>()
    for ((index, walk) in walks.withIndex()) {
        if (walk.used) {
            steps.add(BackendRouteStep("WALK", walk.distance, walk.seconds, (walk.shape ?: changed()).polyline(), "步行"))
        }
        val ride = trips.getOrNull(index) ?: continue
        if (ride.id !in lines) {
            lines[ride.id] = try {
                fetch(baiduLine(city, ride.id)).content.entriesOrEmpty().firstOrNull() as? JsonObject
            } catch (failure: MapFailure) {
                if (failure.kind == MapFailure.Kind.CHECK) throw failure
                null // Optional timetable and intermediate stops. The ride itself is already complete.
            }
        }
        steps.add(
            BackendRouteStep(
                "TRANSIT", ride.distance, ride.seconds, (ride.shape ?: changed()).polyline(),
                transit = details(ride, walk, walks[index + 1], lines[ride.id]),
            ),
        )
    }
    return BaiduLeg(BackendRouteLeg(ext["distance"].amount(), ext["time"].amount(), path.polyline(), steps), path)
}
