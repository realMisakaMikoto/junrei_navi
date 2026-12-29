package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.BaiduMeters
import cn.anitabi.navigator.core.geo.Bd09
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.backend.BackendCoordinate
import cn.anitabi.navigator.data.network.backend.FoundPlace
import cn.anitabi.navigator.data.network.backend.PlaceResults
import cn.anitabi.navigator.data.network.backend.PlaceSearchStatus
import cn.anitabi.navigator.data.network.backend.PlaceSource
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.web.MapTransport
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.mapLabel
import cn.anitabi.navigator.data.network.web.number
import cn.anitabi.navigator.data.network.web.text
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class BaiduPlaces(
    private val transport: MapTransport,
    private val verification: BaiduVerification,
    private val classify: (GeoPoint) -> TerritoryRegion?,
    private val active: () -> Boolean,
    private val limit: MapLimit = MapLimit(1, 60),
) {
    suspend fun find(term: String): PlaceResults = withContext(Dispatchers.Default) {
        val paused = PlaceResults(PlaceSource.BAIDU, PlaceSearchStatus.CHECK_REQUIRED, emptyList())
        if (!active()) return@withContext paused
        val request = baiduSearch(term)
        try {
            val results = try {
                val answer = limit.run(12_000L) {
                    if (!active()) throw StopBaidu()
                    baiduAnswer(transport.get(request))
                }
                val rows = answer.content as? JsonArray ?: if (answer.total == 0) JsonArray(emptyList()) else changed()
                places(rows)
            } catch (failure: MapFailure) {
                if (failure.kind != MapFailure.Kind.CHECK) throw failure
                // The map can show the requested list directly without asking the user a question.
                val answer = verification.ask(BaiduTask.place(term), request, active) as? CheckDecision.PlaceList
                    ?: return@withContext paused
                val rows = try {
                    Json.parseToJsonElement(answer.rows) as? JsonArray
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (rows == null || rows.size !in 1..8) return@withContext paused
                places(rows).ifEmpty { return@withContext paused }
            }
            if (!active()) throw StopBaidu()
            PlaceResults(PlaceSource.BAIDU, PlaceSearchStatus.OK, results)
        } catch (_: StopBaidu) {
            paused
        } catch (e: MapFailure) {
            if (e.kind == MapFailure.Kind.UNAVAILABLE || e.kind == MapFailure.Kind.CHANGED) {
                throw ApiException.UpstreamUnavailable()
            }
            paused
        }
    }

    private fun places(rows: JsonArray): List<FoundPlace> {
        val results = mutableListOf<FoundPlace>()
        var malformed = false
        for (entry in rows.take(32)) {
            val item = entry as? JsonObject ?: continue
            val name = item["name"].text().mapLabel() ?: continue
            val point = optional {
                val metres = compressedPoint(item["geo"]) ?: BaiduMeters(
                    item["x"].number() ?: changed(), item["y"].number() ?: changed(),
                )
                if (abs(metres.x) > 20_040_000 || abs(metres.y) > 20_040_000) changed()
                Bd09.unproject(metres)
            }
            if (point == null) {
                malformed = true
                continue
            }
            if (classify(point) != TerritoryRegion.MAINLAND_CHINA) continue
            val coordinate = BackendCoordinate(point.latitude, point.longitude)
            if (results.none { it.name == name && it.coordinate == coordinate }) {
                results.add(FoundPlace(name, item["addr"].text().mapLabel(), coordinate))
            }
            if (results.size == 8) break
        }
        if (malformed && results.isEmpty()) changed()
        return results
    }
}
