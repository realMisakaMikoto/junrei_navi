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
    private val classify: (GeoPoint) -> TerritoryRegion?,
    private val active: () -> Boolean,
    private val limit: MapLimit = MapLimit(1, 60),
) {
    suspend fun find(term: String, page: BaiduVerification): PlaceResults = withContext(Dispatchers.Default) {
        val paused = PlaceResults(PlaceSource.BAIDU, PlaceSearchStatus.CHECK_REQUIRED, emptyList())
        if (!active()) return@withContext paused
        try {
            // The user's single tap opens the public search in the current picker. A challenge
            // belongs to that same page, and is always handled by the person there.
            val results = limit.interactive {
                val task = BaiduTask.place(term)
                val answer = page.ask(task, task.page, active) as? CheckDecision.PlaceList ?: throw StopBaidu()
                if (!active()) throw StopBaidu()
                if (answer.rows.length > 32_768) changed()
                val rows = Json.parseToJsonElement(answer.rows) as? JsonArray ?: changed()
                if (rows.size !in 1..8) changed()
                places(rows)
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
