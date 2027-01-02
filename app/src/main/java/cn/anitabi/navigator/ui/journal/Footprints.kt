package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.journal.*

internal data class WorkProgress(
    val work: Long,
    val title: String,
    val collected: Int,
    val total: Int?,
    val reached: Int,
    val pending: Int,
    val archived: List<Visit>,
)

internal fun progressPercent(collected: Int, total: Int): String {
    require(total > 0)
    val percent = collected * 100L / total
    return if (collected > 0 && percent == 0L) "不足 1%" else "$percent%"
}

internal data class Footprints(
    val works: List<WorkProgress>,
    val regions: Map<String?, List<Scene>>,
    val venues: List<List<Scene>>,
)

/**
 * Only a complete, verified static generation has had folders removed. API details and offline
 * neighbourhood bundles can populate thumbnails, but do not establish a whole work's frame count.
 */
private fun DiscoverySnapshot?.verifiedFrames(works: Set<Long>): Map<Long, Set<String>> {
    val index = this ?: return emptyMap()
    if (!index.detailsCurrent || index.version.startsWith("offline-") || index.subjects.isEmpty() ||
        (0 until index.pageCount).any { it !in index.loadedPages }) return emptyMap()
    val subjects = index.subjects.filter { it.id in works }.associateBy { it.id }
    val points = index.points.asSequence().filter { it.subjectId in works }.groupBy { it.subjectId }
    return buildMap {
        works.forEach { work ->
            val ids = subjects[work]?.pointIds.orEmpty().toSet()
            val frameIds = points[work].orEmpty().mapTo(hashSetOf()) { it.id }
            if (ids == frameIds) put(work, ids)
        }
    }
}

internal fun List<Visit>.footprints(
    index: DiscoverySnapshot?,
    regionOf: (GeoPoint) -> String?,
): Footprints {
    val personal = filterNot { it.shared }.sortedByDescending { it.dateMillis }
    val works = personal.filter { it.scene.isScene }.groupBy { requireNotNull(it.scene.work).subjectId }
    val frames = index.verifiedFrames(works.keys)
    val progress = works.map { (work, visits) ->
        val ids = frames[work]
        val collected = visits.collectedIds()
        val total = ids?.size?.takeIf { it > 0 }
        val previous = if (ids == null) emptyList() else visits.filter { it.scene.id !in ids }
            .distinctBy { it.scene.id }
        WorkProgress(
            work, visits.first().scene.workName ?: "作品 $work",
            if (ids.isNullOrEmpty()) collected.size else collected.count { it in ids }, total,
            visits.filter { it.status != Shooting.BLOCKED || it.collected }.distinctBy { it.scene.id }.size,
            visits.pendingRetakeIds().size, previous,
        )
    }
    val sites = personal.filter { it.status != Shooting.BLOCKED || it.collected }.map { it.scene }
        .distinctBy { it.work?.subjectId to it.id }
    return Footprints(progress, sites.groupBy { regionOf(it.point.coordinate) }, venueScenes(sites))
}
