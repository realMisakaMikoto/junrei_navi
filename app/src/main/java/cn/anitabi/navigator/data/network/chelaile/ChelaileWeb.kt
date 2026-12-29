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

internal fun shortLine(name: String): String {
    val plain = plain(name)
    return plain.removeSuffix("线路").let { if (it == plain) plain.removeSuffix("路") else it }.ifBlank { plain }
}

private fun JsonObject.id(key: String): String = get(key).value()?.takeIf { it.length in 1..64 } ?: changed()

internal data class Line(val id: String, val direction: String, val name: String, val number: String?) {
    fun matches(query: String): Boolean {
        val wanted = shortLine(query)
        if (shortLine(name) == wanted) return true
        val code = number?.let(::plain) ?: return false
        return code == wanted || code.all(Char::isDigit) && code.trimStart('0').ifEmpty { "0" } == wanted
    }
}

internal data class Prediction(val order: Int, val seconds: Int, val busOrder: Int?)
internal data class Stop(val order: Int, val name: String)

internal class BusDetail(
    val target: Int?,
    val destinations: List<String>,
    val stops: List<Stop>,
    val predictions: List<Prediction>,
) {
    fun boarding(ride: TransitLiveRequest): Int? {
        val start = plain(ride.departureStop)
        val end = plain(ride.arrivalStop)
        val first = stops.singleOrNull { it.name == start } ?: return null
        // A loop can pass the alighting stop once before the boarding point.
        return first.order.takeIf { stops.singleOrNull { it.order > first.order && it.name == end } != null }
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
