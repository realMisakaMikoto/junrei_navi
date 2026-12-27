package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.geo.Gcj02
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendMatrixElement
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** How AMap's web service is called: the limits of a free personal key, in one place to change. */
internal data class AmapOptions(
    val baseUrl: HttpUrl = "https://restapi.amap.com/".toHttpUrl(),
    val timeoutMillis: Long = 8_000L,
    val startsPerSecond: Int = 3,
    /** Above the start limit on purpose: the number of starts per second is what AMap counts. */
    val atOnce: Int = 4,
    val noticesWaitMillis: Long = 1_000L,
    val now: () -> Instant = Instant::now,
    val pause: suspend (Long) -> Unit = { delay(it) },
)

/**
 * AMap's web service, asked with the user's own key. A port of the official server's AMap client:
 * the same endpoints and parameters, without its request signing. Every answer leaves in WGS-84.
 */
internal class AmapClient(
    private val http: ProviderHttp,
    private val keys: ApiKeys,
    private val options: AmapOptions = AmapOptions(),
) {
    private val starts = StartLimiter(options.startsPerSecond, pause = options.pause)
    private val slots = Semaphore(options.atOnce)
    private val cityCodes = CityCodes()

    suspend fun matrix(mode: TravelMode, coordinates: List<GeoPoint>): List<BackendMatrixElement> {
        val converted = convert(coordinates)
        val elements = if (mode == TravelMode.DRIVE) {
            amapDrivingMatrix(converted, ::call)
        } else {
            amapOnFootMatrix(converted, mode, ::call)
        }
        if (elements.none { it.status == "OK" && it.originIndex != it.destinationIndex }) throw ApiException.NoRoute()
        return elements
    }

    suspend fun route(query: RouteQuery): ProviderRoute = joinAmapLegs(
        if (query.mode == TravelMode.TRANSIT) transitLegs(query) else roadLegs(query),
    )

    /** The cheapest question that only a working key can answer. */
    suspend fun checkKey() {
        convert(listOf(KEY_CHECK_PLACE))
    }

    private suspend fun roadLegs(query: RouteQuery): List<ShapedLeg> =
        convert(query.locations).zipWithNext().mapTogether { (origin, destination) ->
            val parameters = mapOf(
                "origin" to origin.amapPair(),
                "destination" to destination.amapPair(),
                "show_fields" to "cost,polyline,navi",
            )
            val strategy = if (query.mode == TravelMode.DRIVE) mapOf("strategy" to "0") else emptyMap()
            readAmapRoad(call("v5/direction/${query.mode.roadPath()}", parameters + strategy), query.mode)
        }

    private suspend fun transitLegs(query: RouteQuery): List<ShapedLeg> {
        // AMap plans from a departure only and cannot leave out kinds of transport.
        if (query.arrivalTime != null || query.travelModes.isNotEmpty()) throw ApiException.InvalidArgument()
        val departure = chinaTime(query.departureTime)
        val (coordinates, cities) = coroutineScope {
            val converted = async { convert(query.locations) }
            val cities = async { query.locations.mapTogether(::cityCode) }
            converted.await() to cities.await()
        }
        return coordinates.zip(cities).zipWithNext().mapTogether { (from, to) ->
            val parameters = mapOf(
                "origin" to from.first.amapPair(),
                "destination" to to.first.amapPair(),
                "date" to departure.format(DateTimeFormatter.ISO_LOCAL_DATE),
                "time" to departure.format(HOUR_AND_MINUTE),
                "strategy" to query.routingPreference.amapStrategy(),
                // Not documented for v5, but only with it does a train have its stops.
                "extensions" to "all",
            )
            transitLeg(parameters, from.second, to.second, departure.toLocalDate())
        }
    }

    /** The older interface leaves out taxis and some last walks, but it alone tells what is wrong on a line. */
    private suspend fun transitLeg(question: Map<String, String>, from: String, to: String, day: LocalDate): ShapedLeg = coroutineScope {
        val cities = mapOf("city1" to from, "city2" to to, "show_fields" to "cost,polyline")
        val route = async { call("v5/direction/transit/integrated", question + cities) }
        val notices = async { if (from == to) lineNotices(question + mapOf("city" to from, "cityd" to to)) else emptyMap() }
        val answer = route.await()
        // A route that is there already does not wait longer for what is wrong on its lines.
        val known = withTimeoutOrNull(options.noticesWaitMillis) { notices.await() }.orEmpty()
        notices.cancel()
        readAmapTransit(answer, day, known)
    }

    /** Nobody misses a route because this could not be asked. */
    private suspend fun lineNotices(question: Map<String, String>): LineNotices = try {
        readLineNotices(call("v3/direction/transit/integrated", question))
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        emptyMap()
    }

    /**
     * AMap's own conversion, for every point a route or distance is asked for. The published
     * transform agrees with it at sea level but is up to about 8 m off on the Tibetan Plateau.
     */
    suspend fun convert(coordinates: List<GeoPoint>): List<GeoPoint> =
        coordinates.chunked(MAX_CONVERSION_BATCH).mapTogether { batch ->
            val payload = call(
                "v3/assistant/coordinate/convert",
                mapOf("coordsys" to "gps", "locations" to batch.joinToString("|") { it.amapPair() }),
            )
            val converted = payload["locations"].stringOrNull()?.split(";")?.map(::parseAmapPair)
            converted?.takeIf { it.size == batch.size } ?: throw unexpectedAnswer()
        }.flatten()

    /** A few metres do not change the city, so this need not wait for AMap's own conversion. */
    private suspend fun cityCode(location: GeoPoint): String {
        val place = Gcj02.fromWgs84(location).amapPair()
        cityCodes[place]?.let { return it }
        val payload = call("v3/geocode/regeo", mapOf("location" to place, "extensions" to "base", "radius" to "1000"))
        val address = payload["regeocode"].requireObject()["addressComponent"].requireObject()
        val code = address["citycode"].stringOrNull()?.takeIf(CITY_CODE::matches)
            ?: address["adcode"].stringOrNull()?.takeIf(AREA_CODE::matches)
            ?: throw unexpectedAnswer()
        cityCodes.remember(place, code)
        return code
    }

    private suspend fun call(path: String, parameters: Map<String, String>): JsonObject {
        val key = keys.key(KeyService.AMAP) ?: throw ApiException.KeyMissing(KeyService.AMAP)
        val url = options.baseUrl.newBuilder().addPathSegments(path)
            .apply { parameters.forEach { (name, value) -> addQueryParameter(name, value) } }
            .addQueryParameter("output", "json")
            .addQueryParameter("key", key.value)
            .build()
        val answer = slots.withPermit { askOnceMoreIfRushed(Request.Builder().url(url).get().build()) }
        val code = answer["infocode"].stringOrNull()
        if (answer["status"].stringOrNull() != "1" || code != SUCCESS_CODE) throw amapFailure(code)
        return answer
    }

    private suspend fun askOnceMoreIfRushed(request: Request): JsonObject {
        val answer = ask(request)
        if (answer["infocode"].stringOrNull() !in AMAP_RUSHED_CODES) return answer
        options.pause(RUSHED_PAUSE_MILLIS)
        return ask(request)
    }

    private suspend fun ask(request: Request): JsonObject {
        starts.awaitTurn()
        return http.json(request, options.timeoutMillis) { status, _ ->
            if (status == HTTP_TOO_MANY_REQUESTS) ApiException.RateLimited() else ApiException.UpstreamUnavailable()
        }.requireObject()
    }

    private fun chinaTime(departureTime: String?): OffsetDateTime {
        val instant = if (departureTime == null) {
            options.now()
        } else {
            runCatching { OffsetDateTime.parse(departureTime).toInstant() }
                .getOrElse { throw ApiException.InvalidArgument() }
        }
        return instant.atOffset(CHINA_OFFSET)
    }

    private companion object {
        const val MAX_CONVERSION_BATCH = 40
        const val RUSHED_PAUSE_MILLIS = 1_100L
        const val SUCCESS_CODE = "10000"
        const val HTTP_TOO_MANY_REQUESTS = 429
        val CHINA_OFFSET: ZoneOffset = ZoneOffset.ofHours(8)
        val HOUR_AND_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val CITY_CODE = Regex("""\d{3,6}""")
        val AREA_CODE = Regex("""\d{6}""")

        /** The middle of Beijing, the same for everyone: checking a key says nothing about its owner. */
        val KEY_CHECK_PLACE = GeoPoint(39.909, 116.397)
    }
}

/** Remembers which city a place is in while the app runs, so the next stretch need not ask again. */
private class CityCodes {
    @Volatile private var known = emptyMap<String, String>()

    operator fun get(place: String): String? = known[place]

    @Synchronized
    fun remember(place: String, code: String) {
        known = (known + (place to code)).entries.toList().takeLast(MAX_PLACES).associate { it.toPair() }
    }

    private companion object {
        const val MAX_PLACES = 500
    }
}

private fun TravelMode.roadPath(): String = when (this) {
    TravelMode.DRIVE -> "driving"
    TravelMode.WALK -> "walking"
    TravelMode.BIKE -> "bicycling"
    TravelMode.TRANSIT -> error("Public transport has a question of its own")
}

private fun TransitRoutingPreference.amapStrategy(): String = when (this) {
    TransitRoutingPreference.LESS_WALKING -> "3"
    TransitRoutingPreference.FEWER_TRANSFERS -> "2"
    TransitRoutingPreference.RECOMMENDED -> "0"
}
