package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.BaiduMeters
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.int
import cn.anitabi.navigator.data.network.web.looksLikeVerification
import cn.anitabi.navigator.data.network.web.record
import cn.anitabi.navigator.data.network.web.value
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

internal const val BAIDU_HOST = "map.baidu.com"
private const val BASE = "https://map.baidu.com/?newmap=1&reqflag=pcmap&biz=1&from=webmap&da_par=direct&pcevaname=pc4.1"
private val departureFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT)
    .withZone(ZoneOffset.ofHours(8))
private val idPattern = Regex("[A-Za-z0-9_-]{1,128}")
private val cityPattern = Regex("[0-9]{1,10}")

internal class BaiduAnswer(val type: Int, val total: Int?, val content: JsonElement?, val city: String)

internal fun baiduAnswer(body: String): BaiduAnswer {
    val source = body.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    if (!source.startsWith("{")) {
        val page = source.take(8192)
        if (looksLikeVerification(page)) {
            throw MapFailure(MapFailure.Kind.CHECK)
        }
        if (source.startsWith("<")) throw MapFailure(MapFailure.Kind.REFUSED)
        changed()
    }
    val answer = try {
        Json.parseToJsonElement(source).record()
    } catch (_: IllegalArgumentException) {
        changed()
    }
    val result = answer["result"].record()
    val challenge = result["anti_session"] as? JsonObject
    // A verification request may have neither a type nor usable content. Never treat it as a miss.
    if (challenge?.get("need_recaptcha") == JsonPrimitive(true)) throw MapFailure(MapFailure.Kind.CHECK)
    val type = result["type"].int() ?: changed()
    if (type == 11 || result["current_null"].int() == 1) throw MapFailure(MapFailure.Kind.REFUSED)
    val error = result["error"]
    if (type == 14 && error.int() == 6) throw MapFailure(MapFailure.Kind.NO_ROUTE)
    if (error != null && error.int() != 0) changed()
    val city = (answer["current_city"] as? JsonObject)?.get("code").value()?.takeIf(cityPattern::matches) ?: "0"
    return BaiduAnswer(type, result["total"].int(), answer["content"], city)
}

internal fun baiduSearch(query: String) =
    "$BASE&qt=s&c=0&pn=0&rn=8&ie=utf-8".toHttpUrl().newBuilder().addQueryParameter("wd", query).build()

private fun BaiduMeters.formatted() = "${Math.round(x)},${Math.round(y)}"

/** Some distinct camera positions round to the very same sn/en. Keep both visits, with no trip between them. */
internal fun sameBaiduStop(from: GeoPoint, to: GeoPoint): Boolean =
    TourOptimizer.haversineMeters(from, to) < 1.0 && Bd09.project(from).formatted() == Bd09.project(to).formatted()

internal fun baiduRoute(
    mode: TravelMode,
    from: GeoPoint,
    to: GeoPoint,
    departure: Instant,
): HttpUrl {
    val start = Bd09.project(from)
    val end = Bd09.project(to)
    val dollars = "$".repeat(2)
    fun label(point: BaiduMeters, name: String): String {
        val stop = if (mode == TravelMode.TRANSIT) "0" else ""
        return "1" + dollars.repeat(2) + point.formatted() + dollars + name + dollars + stop + dollars.repeat(2)
    }
    val pair = "&sn=${label(start, "起点")}&en=${label(end, "终点")}"
    val params = when (mode) {
        TravelMode.WALK -> "walk&c=0$pair&version=6&spath_type=1&run=0"
        TravelMode.BIKE -> "cycle&c=0$pair&version=6&spath_type=1&vehicle=0"
        TravelMode.DRIVE -> "nav&navtp=0&c=0&sy=0&drag=0&sc=0&st=1&ec=0&et=1$pair&version=4&mrs=1&route_traffic=1"
        TravelMode.TRANSIT -> {
            val pad = max(10_000.0, ceil(max(abs(start.x - end.x), abs(start.y - end.y)) / 4))
            val lo = BaiduMeters(minOf(start.x, end.x) - pad, minOf(start.y, end.y) - pad)
            val hi = BaiduMeters(maxOf(start.x, end.x) + pad, maxOf(start.y, end.y) + pad)
            val time = departureFormat.format(departure).replace(":", "%3A")
            "bt&version=5&exptype=dep&exptime=$time&c=0&sc=0&ec=0&pn=0&rn=5&da_src=pcmappg.searchBox.button" +
                "&tn=B_NORMAL_MAP&nn=0&ie=utf-8&l=13&b=(${lo.formatted()}%3B${hi.formatted()})$pair"
        }
    }
    return "$BASE&qt=$params&seckey=-1,-1".toHttpUrl()
}

internal fun baiduLine(city: String, uid: String): HttpUrl {
    if (!cityPattern.matches(city) || !idPattern.matches(uid)) changed()
    // Existing map line identifier checksum. No account credentials are involved.
    val checksum = MessageDigest.getInstance("MD5").digest("qt=bsl&uid=$uid".toByteArray())
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    return "$BASE&qt=bsl&newmap=1&c=$city&uid=$uid&gsign=$checksum&seckey=-1,-1".toHttpUrl()
}

internal fun baiduShapes(city: String, start: BaiduMeters, end: BaiduMeters, stops: List<String>): HttpUrl {
    if (!cityPattern.matches(city) || stops.isEmpty() || !stops.all(idPattern::matches)) changed()
    return ("$BASE&qt=blg&blgtp=0&c=$city&sn=${start.formatted()}&en=${end.formatted()}" +
        "&uids=[${stops.joinToString(",")}]&seckey=-1,-1").toHttpUrl()
}
