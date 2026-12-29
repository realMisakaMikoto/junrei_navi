package cn.anitabi.navigator.data.places

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.discovery.foldSearchText
import java.io.DataInputStream
import java.io.InputStream
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val GUIDE_DATE = "2026-12-27"

internal fun placeKey(value: String) = foldSearchText(value.replace('駅', '站').replace('驛', '站').replace('驿', '站')
    .replace('浜', '滨').replace('沢', '泽').replace('広', '广')).text

internal data class PlaceFacts(
    val key: String, val name: String, val hours: String?, val access: String?, val photo: String?,
) {
    val link: String? get() {
        val type = when (key.firstOrNull()) { 'n' -> "node"; 'w' -> "way"; 'r' -> "relation"; else -> return null }
        val id = key.drop(1).toLongOrNull() ?: return null
        return "https://www.openstreetmap.org/$type/$id"
    }

    fun stale(on: LocalDate) = on.isAfter(LocalDate.parse(GUIDE_DATE).plusMonths(6))
}

internal class PlaceGuide(private val open: (String) -> InputStream) {
    private val loaded = MutableStateFlow<AreaIndex?>(null)
    val areas = loaded.asStateFlow()
    private val japan by lazy { optional { DestinationIndex.read(open("jp/destinations.bin")) } }
    private val world by lazy { optional { DestinationIndex.read(open("world/destinations.bin")) } }
    private val rules by lazy {
        DataInputStream(open("jp/rules.bin").buffered()).use { input ->
            require(input.readInt() == 0x4a505231)
            buildMap {
                repeat(input.readInt()) {
                    put(input.readInt(), ByteArray(input.readInt()).also(input::readFully))
                }
            }
        }
    }

    fun prepare(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val nearby = optional { NearbyNames.read(open("world/nearby.bin")) }
            loaded.value = optional { AreaIndex.read(open("jp/areas.bin"), nearby) }
        }
    }

    /** No background geocoding. Keep this optional data independent of the discovery cache. */
    suspend fun search(text: String, near: GeoPoint?, type: DestinationType = DestinationType.ALL, limit: Int = 8) =
        withContext(Dispatchers.Default) {
            val term = placeKey(text)
            val station = type != DestinationType.LODGING && (term.endsWith("站") || term.endsWith("station"))
            val query = if (station) term.removeSuffix("站").removeSuffix("station") else term
            if (query.isEmpty() && near == null) return@withContext emptyList()
            val city = if (query.isEmpty() && near != null) areas.value?.city(near) else null
            val indexes = listOfNotNull(japan, if (city == null) world else null)
            DestinationIndex.search(indexes, query, near, if (station) DestinationType.STATION else type, limit)
        }

    /** A nearby business with an unrelated name must never supply a restriction for this shot. */
    suspend fun facts(name: String, point: GeoPoint, alias: String? = null): PlaceFacts? = withContext(Dispatchers.Default) {
        if (point.latitude !in 20.0..46.0 || point.longitude !in 122.0..154.0) return@withContext null
        val keys = listOfNotNull(name, alias).map(::placeKey).filter { it.length >= 2 }
        if (keys.isEmpty()) return@withContext null
        optional {
            val matches = mutableListOf<PlaceFacts>()
            for (y in tiles(point.latitude)) for (x in tiles(point.longitude)) {
                val bytes = rules[y * 10000 + x] ?: continue
                GZIPInputStream(bytes.inputStream()).bufferedReader().forEachLine { line ->
                    val r = line.split('\t')
                    if (TourOptimizer.haversineMeters(point, r.location()) <= 80.0 &&
                        (placeKey(r[4]) in keys || r[5].isNotEmpty() && placeKey(r[5]) in keys)) {
                        matches += PlaceFacts(r[2], r[4], r[6].ifBlank { null }, r[7].ifBlank { null }, r[8].ifBlank { null })
                    }
                }
            }
            matches.singleOrNull()
        }
    }

    private fun tiles(value: Double) = floor((value - .0012) * 10).toInt()..floor((value + .0012) * 10).toInt()
    private fun List<String>.location() = GeoPoint(this[0].toDouble() / 100000, this[1].toDouble() / 100000)
    private inline fun <T> optional(load: () -> T): T? = try {
        load()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }
}
