package cn.anitabi.navigator.data.network.direct

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.network.ApiException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal data class TransitousOptions(
    val planUrl: HttpUrl = "https://api.transitous.org/api/v6/plan".toHttpUrl(),
    val timeoutMillis: Long = 12_000L,
    val startsPerSecond: Int = 2,
    val atOnce: Int = 2,
    val now: () -> Instant = Instant::now,
)

/**
 * Japanese public transport from Transitous, a free service run by volunteers that takes no key.
 * A port of the official server's client. The User-Agent names this app and how to reach its
 * maintainer, request starts are spaced, and the phone has a daily limit of its own.
 */
internal class TransitousClient(
    private val http: ProviderHttp,
    private val usage: ProviderUsageMeter,
    private val options: TransitousOptions = TransitousOptions(),
) {
    private val starts = StartLimiter(options.startsPerSecond)
    private val slots = Semaphore(options.atOnce)

    suspend fun route(query: RouteQuery): ProviderRoute {
        val url = planUrl(query)
        val itinerary = chooseItinerary(ask(url, options.timeoutMillis), query)
            ?: longerWalkItinerary(url, query)
            ?: throw ApiException.NoRoute()
        return readItinerary(itinerary)
    }

    /**
     * Asks once more with longer walks to and from the stops. The first question already answered
     * "no ride", so a second one that cannot be asked or fails leaves that answer standing.
     */
    private suspend fun longerWalkItinerary(url: HttpUrl, query: RouteQuery): Itinerary? {
        val tripMeters = TourOptimizer.haversineMeters(query.locations.first(), query.locations.last())
        if (tripMeters < LONGER_WALK_MIN_TRIP_METERS) return null
        val widened = url.newBuilder()
            .addQueryParameter("maxPreTransitTime", LONGER_WALK_SECONDS)
            .addQueryParameter("maxPostTransitTime", LONGER_WALK_SECONDS)
            .build()
        return try {
            chooseItinerary(ask(widened, minOf(options.timeoutMillis, LONGER_WALK_TIMEOUT_MILLIS)), query)
        } catch (_: ApiException) {
            null
        }
    }

    private suspend fun ask(url: HttpUrl, timeoutMillis: Long): JsonObject {
        usage.reserve(UsageCounter.TRANSITOUS)
        return slots.withPermit {
            starts.awaitTurn()
            http.json(Request.Builder().url(url).get().build(), timeoutMillis) { status, _ ->
                if (status == HTTP_TOO_MANY_REQUESTS) ApiException.RateLimited() else ApiException.UpstreamUnavailable()
            }.requireObject()
        }
    }

    private fun planUrl(query: RouteQuery): HttpUrl {
        val time = query.arrivalTime ?: query.departureTime
        val instant = if (time == null) options.now() else time.toInstantOrNull() ?: throw ApiException.InvalidArgument()
        return options.planUrl.newBuilder()
            .addQueryParameter("fromPlace", query.locations.first().placeText())
            .addQueryParameter("toPlace", query.locations.last().placeText())
            // Transitous misreads fractions longer than milliseconds and plans for another day.
            .addQueryParameter("time", instant.truncatedTo(ChronoUnit.SECONDS).toString())
            .apply {
                if (query.arrivalTime != null) addQueryParameter("arriveBy", "true")
                if (query.travelModes.isNotEmpty()) addQueryParameter("transitModes", query.travelModes.motisModes())
            }
            .build()
    }

    private companion object {
        const val HTTP_TOO_MANY_REQUESTS = 429

        /** Transitous walks at most 15 minutes to or from a stop unless asked for more. */
        const val LONGER_WALK_SECONDS = "2400"

        /** Closer than this, a ride found only by walking further to a stop is no help. */
        const val LONGER_WALK_MIN_TRIP_METERS = 1_000.0
        const val LONGER_WALK_TIMEOUT_MILLIS = 5_000L
    }
}

private fun GeoPoint.placeText(): String = String.format(Locale.ROOT, "%.6f,%.6f", latitude, longitude)

private fun List<TransitTravelMode>.motisModes(): String = flatMap { mode ->
    when (mode) {
        TransitTravelMode.BUS -> listOf("BUS", "COACH")
        TransitTravelMode.SUBWAY -> listOf("SUBWAY")
        TransitTravelMode.LIGHT_RAIL -> listOf("TRAM")
        TransitTravelMode.TRAIN -> listOf("RAIL")
    }
}.distinct().joinToString(",")
