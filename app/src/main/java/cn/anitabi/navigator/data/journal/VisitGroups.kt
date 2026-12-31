package cn.anitabi.navigator.data.journal

import java.time.LocalDate

/** Match a route's arrival, photo and note when there is no assigned day. */
internal fun routeStopId(planId: String, pointId: String) = "$planId/$pointId"

/** Neither a place name, a coordinate, nor a short interval proves two visits were the same. */
internal data class VisitKey(
    val work: Long?, val scene: String, val date: LocalDate, val day: String?, val stop: String?,
    val group: String?, val single: String?,
)

internal val Visit.visitKey: VisitKey
    get() {
        val linked = !shared && !stopId.isNullOrBlank() && visitGroup == null
        return VisitKey(scene.work?.subjectId, scene.id, date, dayId.takeIf { linked }, stopId.takeIf { linked },
            visitGroup, id.takeIf { !linked && visitGroup == null })
    }

internal fun Journal.latestAtStop(site: Scene, stopId: String?, date: LocalDate): Visit? {
    if (stopId.isNullOrBlank()) return null
    return visits.asSequence().filter {
        !it.shared && it.stopId == stopId && it.scene.id == site.id && it.scene.work?.subjectId == site.work?.subjectId &&
            it.date == date
    }.maxByOrNull { it.dateMillis }
}

/** Further photos of a return visit follow that visit, without changing the itinerary's own stop ID. */
internal fun Journal.recordAtStop(entry: Visit, separate: Boolean): Journal {
    val group = if (separate) newId() else latestAtStop(entry.scene, entry.stopId, entry.date)?.visitGroup
    return record(entry.copy(visitGroup = group))
}

internal fun Visit.canJoin(other: Visit) =
    !shared && !other.shared && scene.id == other.scene.id && scene.work?.subjectId == other.scene.work?.subjectId &&
        date == other.date && visitKey != other.visitKey && (stopId == null || other.stopId == null || stopId == other.stopId)

/** Regroup one record only. No photo, note, time, itinerary link or retake decision is overwritten. */
internal fun Journal.regroup(entry: Visit, target: Visit?): Journal {
    if (entry.shared || entry !in visits) return this
    if (target != null && (target !in visits || !entry.canJoin(target))) return this
    val group = target?.visitGroup ?: newId()
    val targetKey = target?.visitKey
    return copy(visits = visits.map {
        if (it.id == entry.id || targetKey != null && it.visitKey == targetKey) it.copy(visitGroup = group) else it
    })
}
