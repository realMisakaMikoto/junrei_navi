package cn.anitabi.navigator.data.offline

import cn.anitabi.navigator.data.discovery.DISCOVERY_IMAGE_METADATA_VERSION
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.images.AnitabiImageReference
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.Scene
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal data class OfflineBundle(
    val name: String,
    val area: MapArea,
    val scenes: List<Scene>,
    val id: String = UUID.randomUUID().toString(),
    val updated: Long = System.currentTimeMillis(),
) {
    val uncovered get() = scenes.filterNot { area.contains(it.point.coordinate) }
    val resources get() = mapFontRanges + area.tiles()
    val covers get() = scenes.mapNotNull { it.cover }.distinct()
    val images get() = (scenes.flatMap { it.photos } + covers).distinct()
}

private val Scene.cover get() = AnitabiImageReference.request(work?.imageUrl, AnitabiImageVariant.THUMBNAIL)

/** A read-only index, separate from the network cache. Private waypoints stay in their itinerary. */
internal fun offlineSnapshot(bundles: List<OfflineBundle>, saved: (String) -> Boolean = { true }): DiscoverySnapshot? {
    val places = linkedMapOf<String, Scene>()
    for (bundle in bundles.sortedByDescending { it.updated }) for (site in bundle.scenes) {
        val work = site.work ?: continue
        if (site.personal || !site.id.startsWith("${work.subjectId}::") || site.id.substringAfter("::").isBlank()) continue
        val previous = places[site.id]
        if (previous == null || !previous.detailsLoaded && site.detailsLoaded) places[site.id] = site
    }
    if (places.isEmpty()) return null
    val modified = bundles.maxOf { it.updated }
    val version = "offline-$modified-${places.size}"
    val subjects = places.values.groupBy { requireNotNull(it.work).subjectId }.values.map { group ->
        val first = group.first()
        val work = requireNotNull(first.work)
        // Older downloads only contain the stills. Use an available frame as the offline list preview.
        val preview = first.cover?.takeIf(saved) ?: group.firstOrNull { it.photos.any(saved) }?.point?.imageUrl
        // Keep legacy work metadata for the offline catalogue. Scene labels come from the coordinates.
        DiscoverySubject(work.copy(imageUrl = preview), first.city, first.color, group.map { it.id }, center = first.point.coordinate)
    }
    val points = places.values.map { scene ->
        val point = scene.point
        DiscoveryPoint(
            subjectId = requireNotNull(scene.work).subjectId, rawId = point.id.substringAfter("::"),
            coordinate = point.coordinate, name = point.name, imageUrl = point.imageUrl, episode = scene.episode,
            timecodeSeconds = scene.timecodeSeconds, groupId = scene.group, description = scene.description,
            source = point.origin, sourceUrl = point.originUrl, detailsVersion = version.takeIf { scene.detailsLoaded },
            imageMetadataVersion = DISCOVERY_IMAGE_METADATA_VERSION,
        )
    }
    return DiscoverySnapshot(version, modified, subjects.size, subjects, points)
}

internal val Scene.photos get() = listOf(AnitabiImageVariant.DISPLAY, AnitabiImageVariant.THUMBNAIL)
    .mapNotNull { AnitabiImageReference.request(point.imageUrl, it) }.distinct()

internal enum class ReferenceReadiness(val label: String) {
    READY("可对照"), SMALL("仅缩略图"), MISSING("原资料无图"), ERROR("参考图下载失败"), DETAILS("资料待补全"), PLACE("自选地点"),
}

internal data class BundleCheck(
    val bundle: OfflineBundle,
    val saved: Int,
    val total: Int,
    val references: Map<String, ReferenceReadiness>,
    val bytes: Long,
    val issue: String? = null,
) {
    val missing get() = references.filterValues { it in missingStates }
    val prepared get() = issue == null && saved == total && missing.isEmpty() && bundle.uncovered.isEmpty()

    fun changesFrom(selected: List<Scene>): List<Scene> {
        val original = bundle.scenes.associateBy { it.id }
        return selected.filter { scene ->
            val old = original[scene.id]
            old == null || old.point.coordinate != scene.point.coordinate ||
                scene.point.imageUrl != null && old.point.imageUrl != scene.point.imageUrl
        }
    }
}

internal data class DownloadStatus(
    val id: String, val label: String, val done: Int = 0, val total: Int = 0, val bytes: Long = 0,
    val sceneId: String? = null,
)

internal fun BundleCheck.photoStatus(id: String, task: DownloadStatus?): String? {
    val ref = references[id] ?: return null
    if (task?.id != bundle.id || ref !in missingStates) return ref.label
    return when {
        task.sceneId == id -> "正在下载参考图"
        task.sceneId != null -> "等待核验"
        else -> "正在核验资料"
    }
}

private val missingStates = setOf(ReferenceReadiness.ERROR, ReferenceReadiness.SMALL, ReferenceReadiness.DETAILS)

internal fun fileSizeText(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(java.util.Locale.ROOT, bytes.toDouble() / 1_000_000)
    bytes > 0 -> "${(bytes + 999) / 1000} KB"
    else -> "0 KB"
}
