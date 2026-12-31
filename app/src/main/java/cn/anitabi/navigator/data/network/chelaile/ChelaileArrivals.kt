package cn.anitabi.navigator.data.network.chelaile

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.network.backend.BackendCoordinate
import cn.anitabi.navigator.data.network.backend.BackendTransitLiveResponse
import cn.anitabi.navigator.data.network.backend.TransitLiveApi
import cn.anitabi.navigator.data.network.backend.TransitLiveRequest
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private val noTime = BackendTransitLiveResponse()

private class Memory<K, V>(private val lifetime: Long, private val size: Int, private val clock: () -> Long) {
    private val cache = LinkedHashMap<K, Pair<Long, V>>()

    operator fun get(key: K): V? {
        val (at, value) = cache[key] ?: return null
        if (clock() - at in 0 until lifetime) return value
        cache.remove(key)
        return null
    }

    operator fun set(key: K, value: V) {
        cache.remove(key)
        if (cache.size >= size) cache.remove(cache.keys.first())
        cache[key] = clock() to value
    }

    fun remove(key: K) { cache.remove(key) }
}

/** The foreground card follows one ride. A second collector can reuse its work, but never another stop's time. */
internal class ChelaileArrivals(
    private val web: ChelaileWeb,
    private val classify: (GeoPoint) -> TerritoryRegion?,
    private val active: () -> Boolean,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val now: () -> Instant = Instant::now,
) : TransitLiveApi {
    private data class Ride(val city: String, val line: Line, val order: Int)
    private class Observed(val detail: BusDetail, val at: String, val elapsed: Long)
    private val gate = Mutex()
    private val cities = Memory<String, String>(24 * HOUR, 64, clock)
    private val searches = Memory<Pair<String, String>, List<Line>>(HOUR, 64, clock)
    private val rides = Memory<List<String>, Ride>(6 * HOUR, 64, clock)
    private val misses = Memory<List<String>, Boolean>(10 * MINUTE, 64, clock)
    private val details = Memory<Ride, Observed>(10_000L, 24, clock)

    override suspend fun arrival(request: TransitLiveRequest): BackendTransitLiveResponse = withContext(Dispatchers.Default) {
        gate.withLock {
            if (!active() || !mainland(request.boarding) || !mainland(request.alighting)) return@withLock noTime
            val answer = lookup(request)
            if (active()) answer else noTime
        }
    }

    private fun mainland(stop: BackendCoordinate) =
        classify(GeoPoint(stop.latitude, stop.longitude)) == TerritoryRegion.MAINLAND_CHINA

    private suspend fun lookup(request: TransitLiveRequest): BackendTransitLiveResponse {
        val stop = request.boarding
        val tile = String.format(Locale.ROOT, "%.2f,%.2f", stop.latitude, stop.longitude)
        val city = cities[tile] ?: (web.city(stop) ?: "-1").also { cities[tile] = it }
        if (city == "-1") return noTime
        val key = listOf(
            city, request.lineName, request.direction.orEmpty(), request.departureStop, request.arrivalStop,
            request.stopCount?.toString().orEmpty(),
        ).map(::plain)
        val search = city to plain(request.lineName)
        if (misses[key] == true) return noTime
        rides[key]?.let { known ->
            predict(known, request)?.let { return it }
            rides.remove(key)
            searches.remove(search)
            details.remove(known.copy(order = 0))
        }
        val lines = searches[search] ?: run {
            val full = web.search(city, request.lineName).filter { it.matches(request.lineName) }
            val short = shortLine(request.lineName)
            val matches = if (full.isEmpty() && short != search.second) {
                web.search(city, short).filter { it.matches(request.lineName) }
            } else full
            matches.also { searches[search] = it }
        }
        val candidates = mutableListOf<Pair<Ride, Boolean>>()
        if (lines.size <= 6) for (line in lines) {
            val observation = observe(Ride(city, line, 0), stop) ?: continue
            val order = observation.detail.boarding(request, line.name) ?: continue
            val direction = request.direction?.let(::plain)
            candidates.add(Ride(city, line, order) to (direction != null && direction in observation.detail.destinations))
        }
        val best = candidates.filter { it.second }.ifEmpty { candidates }.singleOrNull()?.first
        if (best == null) {
            misses[key] = true
            return noTime
        }
        val result = predict(best, request) ?: return noTime
        rides[key] = best
        return result
    }

    private suspend fun observe(ride: Ride, near: BackendCoordinate): Observed? {
        details[ride]?.let { return it }
        val answer = web.detail(ride.city, ride.line, ride.order, near) ?: return null
        val found = Observed(answer, now().toString(), clock())
        details[ride] = found
        if (ride.order == 0) answer.target?.takeIf { it > 0 }?.let { details[ride.copy(order = it)] = found }
        return found
    }

    private suspend fun predict(ride: Ride, request: TransitLiveRequest): BackendTransitLiveResponse? {
        val latest = observe(ride, request.boarding) ?: return null
        val detail = latest.detail
        if (detail.boarding(request, ride.line.name) != ride.order) return null
        if (detail.target != null && detail.target != ride.order) return noTime
        val first = detail.predictions.filter { it.order == ride.order }.minByOrNull { it.seconds } ?: return noTime
        return BackendTransitLiveResponse(
            etaSeconds = first.seconds.toLong(), observedAt = latest.at,
            stopsAway = first.busOrder?.let { (ride.order - it).coerceAtLeast(0) },
            ageMillis = (clock() - latest.elapsed).coerceAtLeast(0L),
        )
    }
}
