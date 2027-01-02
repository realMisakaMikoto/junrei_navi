package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.places.placeKey
import java.time.Duration
import java.time.LocalTime
import kotlin.math.ceil
import kotlin.math.min

internal enum class Interest(val label: String) {
    BALANCED("综合"), WISH("想去优先"), RETAKE("补拍优先"), NEW("没去过"),
}

internal data class OutingRequest(
    val day: JournalDay,
    val available: Int = 240,
    val minutes: Int = 15,
    val works: Set<Long> = emptySet(),
    val area: String = "",
    val interest: Interest = Interest.BALANCED,
    val includeMore: Boolean = true,
    /** Only unscheduled map picks can be fitted into the budget. Never drop a stop from an existing day. */
    val fromDraft: Boolean = false,
) {
    val budget: Int get() {
        val back = day.returnBy?.let { LocalTime.parse(it) } ?: return available
        val delta = Duration.between(LocalTime.parse(day.startsAt), back).toMinutes().toInt()
        return min(available, if (delta < 0) delta + 1440 else delta)
    }
}

/** Resolve a temporary point only for the offline estimate. The saved day must keep its live start. */
internal fun OutingRequest.forEstimate(here: GeoPoint?): OutingRequest? {
    if (day.start != null) return this
    return here?.let { copy(day = day.copy(start = personalPlace("当前位置", it))) }
}

internal data class Option(val stop: DayStop, val reason: String, val score: Int = 0)
internal data class Suggestion(
    val request: OutingRequest,
    val chosen: List<Option>,
    val alternatives: List<Option>,
    val unavailable: Int = 0,
) {
    val day get() = request.day.copy(stops = request.day.stops.filterNot { it.status == StopStatus.PLANNED } + chosen.map { it.stop })
    val travel get() = travelMinutes(day)
    val total get() = travel + day.dwell
    val remaining get() = request.budget - total

    fun add(option: Option): Suggestion {
        if (option !in alternatives) return this
        val order = chosen.toMutableList()
        order.add(bestPosition(request.day, order, option).first, option)
        return copy(chosen = order, alternatives = alternatives - option)
    }

    fun remove(option: Option): Suggestion {
        if (option.stop.required || option !in chosen) return this
        return copy(chosen = chosen - option, alternatives = listOf(option) + alternatives)
    }

    fun move(index: Int, change: Int): Suggestion {
        if (index !in chosen.indices || index + change !in chosen.indices) return this
        val order = chosen.toMutableList()
        order.add(index + change, order.removeAt(index))
        return copy(chosen = order)
    }

    fun trim(): Suggestion {
        var result = this
        while (result.remaining < 0) {
            val optional = result.chosen.filterNot { it.stop.required }.minByOrNull { it.score } ?: break
            result = result.remove(optional)
        }
        return result
    }
}

/** Explicit rough allowances for a disconnected device. Never treated as real timetables or directions. */
private fun minutesBetween(a: Scene?, b: Scene?, mode: TravelMode): Int {
    if (a == null || b == null) return 0
    val meters = TourOptimizer.haversineMeters(a.point.coordinate, b.point.coordinate)
    if (meters < 10.0) return 0
    val walk = meters * 1.25 / 70.0
    val minutes = when (mode) {
        TravelMode.TRANSIT -> min(walk, 12 + meters * 1.25 / 340.0)
        TravelMode.BIKE -> meters * 1.25 / 210.0
        TravelMode.DRIVE -> 5 + meters * 1.35 / 420.0
        else -> walk
    }
    return ceil(minutes).toInt()
}

internal fun travelMinutes(day: JournalDay) = day.sites.zipWithNext().sumOf { (a, b) -> minutesBetween(a, b, day.mode) }

private fun bestPosition(day: JournalDay, ordered: List<Option>, place: Option): Pair<Int, Int> {
    var best = Int.MAX_VALUE
    var index = 0
    for (i in ordered.size downTo 0) {
        val a = ordered.getOrNull(i - 1)?.stop?.scene ?: day.start
        val b = ordered.getOrNull(i)?.stop?.scene ?: day.station
        val added = minutesBetween(a, place.stop.scene, day.mode) + minutesBetween(place.stop.scene, b, day.mode) -
            minutesBetween(a, b, day.mode)
        if (added < best) {
            best = added
            index = i
        }
    }
    return index to best
}

/** All ranking is local. The day, including optional stops already chosen, stays intact until approval. */
internal fun suggest(
    request: OutingRequest,
    journal: Journal,
    snapshot: DiscoverySnapshot?,
    areas: Map<String, String>,
    sameRegion: (GeoPoint) -> Boolean = { true },
    cancel: () -> Unit = {},
): Suggestion {
    val source = request.day
    val day = if (!request.fromDraft) source else source.copy(stops = source.stops.mapNotNull { stop ->
        when {
            stop.status != StopStatus.PLANNED -> stop
            stop.required -> stop.copy(minutes = request.minutes)
            else -> null
        }
    })
    val origin = requireNotNull(day.start).point.coordinate
    require(request.available in 1..1440 && request.minutes in 1..999)
    val existing = day.allSites.mapTo(hashSetOf()) { it.id }
    val favorites = journal.favorites.associate { it.scene.id to it.wish }
    val history = journal.visits.filterNot { it.shared }.sortedByDescending { it.dateMillis }.distinctBy { it.scene.id }
    val visited = history.associate { it.scene.id to it.status }
    val retakes = journal.visits.pendingRetakeIds()
    val workMap = snapshot?.subjects.orEmpty().associateBy { it.id }
    val query = placeKey(request.area)
    val sameArea = areas.values.distinct().filter { query in placeKey(it) }.toSet()
    val matches = mutableListOf<Option>()
    val originWork = source.next.mapNotNull { it.scene.work?.subjectId }.toSet()
    val distances = hashMapOf<String, Double>()
    fun consider(scene: Scene, distance: Double, draft: DayStop? = null) {
        if (!scene.isScene || !existing.add(scene.id)) return
        val work = scene.work?.subjectId
        val inSeries = work in request.works
        if (request.works.isNotEmpty() && !inSeries) return
        if (query.isNotBlank() && areas[scene.id] !in sameArea && query !in placeKey(scene.name)) return
        val status = visited[scene.id]
        if (request.interest == Interest.NEW && status != null) return
        val reasons = mutableListOf<String>()
        var score = 0
        if (draft != null) {
            reasons.add("选点草稿")
            score += 200
        }
        if (inSeries || work in originWork) {
            reasons.add(if (inSeries) "偏好作品" else "同一作品")
            score += 26
        }
        if (scene.id in retakes) {
            reasons.add("待补拍")
            score += if (request.interest == Interest.RETAKE) 160 else 44
        } else if (status == Shooting.BLOCKED) {
            reasons.add("上次无法进入，需确认")
            score -= 60
        } else if (status != null) score -= 26
        val wish = favorites[scene.id]
        if (wish != null) {
            reasons.add(if (wish) "想去" else "已收藏")
            score += if (request.interest == Interest.WISH) (if (wish) 150 else 80) else if (wish) 38 else 24
        }
        if (reasons.isEmpty()) reasons.add(if (query.isNotEmpty()) "指定片区" else if (status != null) "附近已访" else "附近未访")
        if (scene.point.imageUrl != null) score += 3
        distances[scene.id] = distance
        val stop = draft?.copy(minutes = request.minutes) ?: DayStop(scene, request.minutes, required = false)
        matches += Option(stop, reasons.joinToString(" · "), score)
    }
    val selected = day.next.map { Option(it, if (it.required) "必去" else "原有安排", 200) }.toMutableList()
    if (!request.includeMore && !request.fromDraft) return Suggestion(request, selected, emptyList())
    val reach = when (day.mode) {
        TravelMode.WALK -> 56
        TravelMode.BIKE -> 168
        TravelMode.DRIVE -> 312
        else -> 272
    } * request.budget
    fun distance(point: GeoPoint) = TourOptimizer.haversineMeters(origin, point)
    if (request.fromDraft) source.next.forEach { stop ->
        cancel()
        if (!stop.required) {
            val meters = distance(stop.scene.point.coordinate)
            if (meters <= reach) consider(stop.scene, meters, stop)
        }
    }
    if (request.includeMore) {
        val saved = journal.favorites.map { it.scene } + history.map { it.scene }
        snapshot.resolveScenes(saved).forEach { scene ->
            val meters = distance(scene.point.coordinate)
            if (meters <= reach) consider(scene, meters)
        }
        snapshot?.points?.forEachIndexed { i, point ->
            if (i % 256 == 0) cancel()
            if (point.id in existing || point.loadedName == null || !point.detailsLoaded ||
                request.works.isNotEmpty() && point.subjectId !in request.works) return@forEachIndexed
            val meters = distance(point.coordinate)
            if (meters <= reach) consider(point.asScene(workMap[point.subjectId]), meters)
        }
    }
    val ranked = matches.sortedWith(compareByDescending<Option> {
        it.score - distances.getValue(it.stop.scene.id) / if (day.mode == TravelMode.WALK) 130.0 else 600.0
    }.thenBy { it.stop.scene.id })
    // Avoid filling an entire outing with stills of one building. Other angles remain selectable.
    val pool = ranked.take(320).filter { sameRegion(it.stop.scene.point.coordinate) }
    val groups = venueScenes(selected.map { it.stop.scene } + pool.map { it.stop.scene })
    val leads = groups.mapTo(hashSetOf()) { it.first().id }
    var used = travelMinutes(day) + day.dwell
    val extras = mutableListOf<Option>()
    for (option in pool) {
        cancel()
        if (option.stop.scene.id in leads && used + request.minutes <= request.budget) {
            val (index, added) = bestPosition(day, selected, option)
            if (used + request.minutes + added <= request.budget) {
                used += request.minutes + added
                selected.add(index, option)
                continue
            }
        }
        extras += option
    }
    val next = extras.sortedByDescending { it.stop.scene.id in leads }
    return Suggestion(request, selected, next.take(20), ranked.take(320).size - pool.size)
}
