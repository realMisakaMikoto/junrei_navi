package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import kotlinx.serialization.Serializable

/** A point as it was known when it was chosen. Still readable after an index update or loss of network. */
@Serializable
internal data class Scene(
    val point: PilgrimagePoint,
    val work: Anime? = null,
    val city: String? = null,
    val color: String? = null,
    val episode: String? = null,
    val timecodeSeconds: Double? = null,
    val description: String? = null,
    val group: String? = null,
    val detailsLoaded: Boolean = true,
    val personal: Boolean = false,
) {
    val id get() = point.id
    val name get() = point.name
    val workName get() = work?.let { it.nameCn?.takeIf(String::isNotBlank) ?: it.name }
    val isScene get() = !personal && work != null
}

internal fun DiscoveryPoint.asScene(subject: DiscoverySubject?) = Scene(
    toPilgrimagePoint(), subject?.anime, null, subject?.color, episode, timecodeSeconds,
    description, groupId, detailsLoaded,
)

internal fun sceneOf(point: PilgrimagePoint, fallback: Anime): Scene {
    val workId = point.id.substringBefore("::", "").toLongOrNull() ?: fallback.subjectId
    if (workId == -1L) return Scene(point, personal = true)
    val parts = cn.anitabi.navigator.core.model.placeNameOf(point.name)
    val work = if (workId == fallback.subjectId) fallback else Anime(workId, parts.work ?: "作品 $workId")
    return Scene(point.copy(name = parts.name), work, detailsLoaded = point.id.indexOf("::") < 0)
}

internal fun DiscoverySnapshot?.resolveScenes(scenes: List<Scene>): List<Scene> {
    val index = this ?: return scenes
    val ids = scenes.mapTo(hashSetOf()) { it.id }
    val points = index.points.filter { it.id in ids }.associateBy { it.id }
    val works = index.subjects.associateBy { it.id }
    return scenes.map { scene ->
        val loaded = points[scene.id] ?: return@map scene
        scene.withDetails(loaded, works[loaded.subjectId])
    }
}

/** A newer index may supply a frame and a title, but cannot move a saved stop. */
internal fun Scene.withDetails(loaded: DiscoveryPoint, subject: DiscoverySubject?): Scene {
    if (personal || !loaded.detailsLoaded || loaded.id != id) return this
    val details = loaded.asScene(subject)
    return details.copy(
        point = details.point.copy(
            name = loaded.loadedName ?: name,
            coordinate = point.coordinate,
            imageUrl = details.point.imageUrl ?: point.imageUrl,
            origin = details.point.origin ?: point.origin,
            originUrl = details.point.originUrl ?: point.originUrl,
        ),
        work = details.work ?: work,
        // v0.6.1 stored the filing city of the whole series. Never treat it as a geocode.
        city = null,
        color = details.color ?: color,
        episode = details.episode ?: episode,
        timecodeSeconds = details.timecodeSeconds ?: timecodeSeconds,
        description = details.description ?: description,
    )
}
