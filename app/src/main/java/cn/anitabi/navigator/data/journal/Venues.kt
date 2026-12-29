package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import java.text.Normalizer
import java.util.Locale

/** A shared street, a folder or coincident GPS fixes alone never imply one venue. */
private val generic = setOf("交差点", "路口", "十字路口", "踏切", "公園", "公园", "住宅街", "横断歩道",
    "海岸", "バス停", "公交站", "车站", "神社", "階段", "楼梯", "路地", "自宅", "未命名地点", "unknown", "bridge", "street")
private const val MAX_SPAN_METRES = 40.0

private fun venueKey(name: String?): String? = name?.let {
    Normalizer.normalize(it, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filterNot(Char::isWhitespace)
}?.takeIf { it.length >= 3 && it !in generic && it.any(Char::isLetter) }

private fun <T> grouped(items: List<T>, key: (T) -> String?, at: (T) -> GeoPoint): List<List<T>> {
    val result = mutableListOf<MutableList<T>>()
    val named = hashMapOf<String, MutableList<MutableList<T>>>()
    items.forEach { item ->
        val groups = key(item)?.let { named.getOrPut(it) { mutableListOf() } }
        val group = groups?.find { members ->
            members.all { TourOptimizer.haversineMeters(at(item), at(it)) <= MAX_SPAN_METRES }
        }
        if (group == null) {
            val members = mutableListOf(item)
            groups?.add(members)
            result.add(members)
        } else group.add(item)
    }
    return result
}

internal fun venueShots(points: List<DiscoveryPoint>): List<List<DiscoveryPoint>> =
    grouped(points, { venueKey(it.loadedName.takeIf { _ -> it.detailsLoaded }) }, DiscoveryPoint::coordinate)

internal fun venueScenes(sites: List<Scene>): List<List<Scene>> =
    grouped(sites, { if (it.isScene && it.detailsLoaded) venueKey(it.name) else null }, { it.point.coordinate })

/** Only consecutive planned frames can share time. Keep every original minute value for splitting or moving. */
internal fun JournalDay.timedStops(): List<DayStop> {
    val upcoming = next
    if (!shareVenueTime) return upcoming
    val result = mutableListOf<DayStop>()
    var i = 0
    while (i < upcoming.size) {
        val first = upcoming[i]
        val key = venueKey(first.scene.name).takeIf { first.scene.isScene && first.scene.detailsLoaded }
        var end = i + 1
        while (key != null && end < upcoming.size) {
            val other = upcoming[end].scene
            if (!other.isScene || !other.detailsLoaded || venueKey(other.name) != key) break
            if ((i until end).any {
                TourOptimizer.haversineMeters(upcoming[it].scene.point.coordinate, other.point.coordinate) > MAX_SPAN_METRES
            }) break
            end++
        }
        val minutes = upcoming.subList(i, end).maxOf { it.minutes }
        result.add(first.copy(minutes = minutes))
        for (extra in i + 1 until end) result.add(upcoming[extra].copy(minutes = 0))
        i = end
    }
    return result
}
