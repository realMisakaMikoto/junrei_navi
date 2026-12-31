package cn.anitabi.navigator.data.network.chelaile

import cn.anitabi.navigator.data.network.backend.BackendCoordinate
import cn.anitabi.navigator.data.network.backend.TransitLiveRequest
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import cn.anitabi.navigator.data.network.web.array
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.entriesOrEmpty
import cn.anitabi.navigator.data.network.web.int
import cn.anitabi.navigator.data.network.web.mapLabel
import cn.anitabi.navigator.data.network.web.record
import cn.anitabi.navigator.data.network.web.text
import cn.anitabi.navigator.data.network.web.value
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val BUS_HOST = "web.chelaile.net.cn"
private val options = linkedMapOf(
    "s" to "h5", "wxs" to "wx_app", "sign" to "1", "h5RealData" to "1", "v" to "3.11.28",
    "src" to "weixinapp_cx", "ctm_mp" to "mp_wx", "vc" to "2", "favoriteGray" to "1",
    "gpstype" to "wgs", "geo_type" to "wgs", "scene" to "1256",
)

// The H5 wire checksum includes empty fields, in order. No user credential is sent.
internal fun h5Checksum(fields: Map<String, String>): String {
    val text = fields.entries.joinToString("&") { "\"${it.key}\"=\"${it.value}\"" }
    return MessageDigest.getInstance("MD5").digest((text + "qwihrnbtmj").toByteArray())
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

private fun BackendCoordinate.parameters() = linkedMapOf(
    "lat" to latitude.toString(), "lng" to longitude.toString(),
    "geo_lat" to latitude.toString(), "geo_lng" to longitude.toString(),
)

internal fun plain(name: String) = Normalizer.normalize(name, Normalizer.Form.NFKC)
    .filterNot(Char::isWhitespace).uppercase(Locale.ROOT)

private val loopSuffix = Regex("""(?:\([内外][圈环]\)|[内外][圈环])$""")
private val routeSuffix = Regex("""(?:线路|路)$""")
private fun loopSide(name: String) = loopSuffix.find(plain(name))?.value?.removePrefix("(")?.first()

internal fun shortLine(name: String): String {
    val full = plain(name)
    return full.replace(loopSuffix, "").replace(routeSuffix, "").ifEmpty { full }
}

private fun JsonObject.id(key: String): String = get(key).value()?.takeIf { it.length in 1..64 } ?: changed()

internal data class Line(val id: String, val direction: String, val name: String, val number: String?) {
    fun matches(query: String): Boolean {
        val side = loopSide(query)
        val listedSide = loopSide(name)
        if (side != null && listedSide != null && side != listedSide) return false
        val wanted = shortLine(query)
        val listed = shortLine(name)
        if (listed == wanted) return true
        // A shared numeric code must not turn 夜146 or 146路区间 into 146.
        if (listed.any(Char::isDigit) && !listed.all(Char::isDigit)) return false
        val code = number?.let(::plain) ?: return false
        return code == wanted || code.all(Char::isDigit) && code.trimStart('0').ifEmpty { "0" } == wanted
    }
}

internal data class Prediction(val order: Int, val seconds: Int, val busOrder: Int?)
internal data class Stop(val order: Int, val name: String)

// Strip only a stop marker, never a platform number, an exit or a street in brackets.
private val stopSuffix = Regex("""(?:\(公交(?:车)?站\)|公交(?:车)?站|站)$""")
private fun stopBase(name: String) = name.replace(stopSuffix, "").ifEmpty { name }

internal class BusDetail(
    val target: Int?,
    val destinations: List<String>,
    val stops: List<Stop>,
    val predictions: List<Prediction>,
) {
    // Baidu can append 站 to a bus stop. Prefer the full name anywhere on this line,
    // even if its position rules out this direction.
    private fun stopName(label: String): String? {
        val name = plain(label)
        if (stops.any { it.name == name }) return name
        val base = stopBase(name)
        return stops.asSequence().map(Stop::name).filter { listed ->
            val other = stopBase(listed)
            listed == base || other == name || other == base
        }.distinct().singleOrNull()
    }

    fun boarding(ride: TransitLiveRequest, lineName: String = ride.lineName): Int? {
        val loop = stops.size > 2 && stops.first().name == stops.last().name
        // A generic line number can stand for both directions of a loop, but not an unrelated through route.
        if (!loop && loopSide(ride.lineName) != null && loopSide(lineName) == null) return null
        val start = stopName(ride.departureStop) ?: return null
        val end = stopName(ride.arrivalStop) ?: return null
        // The final occurrence of the terminus is for alighting only.
        val boardingStops = if (loop) stops.subList(0, stops.lastIndex) else stops
        val first = boardingStops.singleOrNull { it.name == start } ?: return null
        // A loop can pass the alighting stop once before the boarding point.
        val last = stops.singleOrNull { it.order > first.order && it.name == end } ?: return null
        if (loop && ride.stopCount != null && last.order - first.order != ride.stopCount) return null
        return first.order
    }
}

internal class ChelaileWeb(
    private val transport: MapTransport,
    private val limit: MapLimit = MapLimit(2, 600),
    private val active: () -> Boolean = { true },
) {
    suspend fun city(at: BackendCoordinate): String? {
        val result = ask("/goocity/city/localCity", mapOf("cityId" to "040", "localCityId" to "undefined") + at.parameters())
        return result.record()["localCity"].record().id("cityId").takeUnless { it == "-1" }
    }

    suspend fun search(city: String, line: String): List<Line> {
        val data = ask(
            "/bus/query!nSearch.action",
            mapOf("cityId" to city, "localCityId" to city, "key" to line, "supportPhyStn" to "true"),
        )
        return data.record()["result"].record()["lines"].array().map {
            val row = it.record()
            val name = row["name"].text().mapLabel()
            val number = row["lineNo"].text().mapLabel()
            if (name == null && number == null) changed()
            Line(row.id("lineId"), row["direction"].value()?.takeIf { v -> v.length in 1..64 } ?: "0", name.orEmpty(), number)
        }
    }

    suspend fun detail(city: String, line: Line, order: Int, stop: BackendCoordinate): BusDetail? {
        val fields = linkedMapOf(
            "cityId" to city, "localCityId" to city, "lineId" to line.id, "direction" to line.direction,
            "stationId" to "", "targetOrder" to order.toString(),
        ) + stop.parameters() + mapOf("userId" to "", "h5Id" to "", "unionId" to "", "accountId" to "", "secret" to "")
        val data = ask("/bus/line!lineDetail.action", fields) ?: return null
        val info = data["line"].record()
        val stops = data["stations"].array().map {
            val row = it.record()
            Stop(row["order"].int() ?: changed(), plain(row["sn"].text().mapLabel() ?: changed()))
        }
        val predictions = buildList {
            for (entry in data["buses"].entriesOrEmpty()) {
                val bus = entry.record()
                if (bus["rType"].int() == 1) continue
                val busOrder = bus["order"].int()?.takeIf { it >= 0 }
                for (raw in bus["travels"].entriesOrEmpty()) {
                    val travel = raw.record()
                    if (travel["rType"].int() == 1) continue
                    val station = travel["order"].int() ?: continue
                    val seconds = travel["travelTime"].int()?.takeIf { it >= 0 } ?: continue
                    add(Prediction(station, seconds, busOrder))
                }
            }
        }
        return BusDetail(
            data["targetOrder"].int(),
            listOfNotNull(info["endSn"].text(), info["destinationName"].text()).map(::plain),
            stops, predictions,
        )
    }

    private suspend fun ask(path: String, query: Map<String, String>): JsonObject? {
        val fields = options + query
        val builder = "https://$BUS_HOST/api$path".toHttpUrl().newBuilder()
        fields.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        val url = builder.addQueryParameter("cryptoSign", h5Checksum(fields)).build()
        val envelope = limit.run(2_500) {
            if (!active()) throw MapFailure(MapFailure.Kind.PAUSED)
            val text = transport.get(url).trim()
            if (text.startsWith("<")) throw MapFailure(MapFailure.Kind.REFUSED)
            val left = text.indexOf('{')
            val right = text.lastIndexOf('}')
            if (left < 0 || right <= left) changed()
            Json.parseToJsonElement(text.substring(left, right + 1)).record()["jsonr"].record()
        }
        return when (envelope["status"].value()) {
            null, "00" -> envelope["data"].record()
            "10004" -> null
            else -> changed()
        }
    }
}
