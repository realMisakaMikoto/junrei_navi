package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.isNameMissing
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.discovery.DISCOVERY_IMAGE_METADATA_VERSION
import cn.anitabi.navigator.data.images.AnitabiImageReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

/** Supplements the pictures and names of chosen places only; a current source without one never triggers forced requests. */
internal fun observePlannerDraftImages(
    drafts: PlannerDraftRepository,
    discovery: DiscoveryRepository,
    scope: CoroutineScope,
): Job = scope.launch {
    var round: Pair<String, String>? = null
    val attempted = mutableMapOf<Long, Set<String>>()
    var indexedPoints: List<DiscoveryPoint>? = null
    var byId = emptyMap<String, DiscoveryPoint>()
    combine(drafts.state, discovery.state) { draft, data -> draft to data }.collect { (stored, data) ->
        val draft = stored.draft
        val snapshot = data.snapshot
        if (!stored.initialized || draft == null || snapshot == null) return@collect
        val currentRound = draft.draftId to snapshot.version
        if (round != currentRound) { round = currentRound; attempted.clear() }
        if (draft.selectedPoints.none(PilgrimagePoint::isIncomplete)) return@collect
        if (indexedPoints !== snapshot.points) {
            indexedPoints = snapshot.points
            byId = snapshot.points.associateBy(DiscoveryPoint::id)
        }
        val looks = missingLooks(draft, byId)
        drafts.supplementPointImages(draft.draftId, looks.images)
        drafts.supplementPointNames(draft.draftId, looks.names)
        val subjects = looks.unknownBySubject
        attempted.keys.retainAll(subjects.keys)
        if (data.paused) return@collect
        for ((subject, targets) in subjects) {
            if (attempted[subject] == targets) continue
            if (drafts.state.value.draft?.draftId != draft.draftId ||
                discovery.state.value.snapshot?.version != snapshot.version || discovery.state.value.paused) break
            attempted[subject] = targets
            try {
                discovery.ensureSubjectDetails(subject)
                if (discovery.state.value.paused) { attempted.remove(subject); break }
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                // A background pause cancels the source request, not this app-scoped observer.
                attempted.remove(subject)
                break
            }
        }
    }
}

private fun PilgrimagePoint.isIncomplete(): Boolean = imageUrl == null || isNameMissing(name)

/** What is known by now of the pictures and names that chosen places lack, and the works to ask about the rest. */
private class MissingLooks(
    val images: Map<String, String>,
    val names: Map<String, String>,
    val unknownBySubject: Map<Long, Set<String>>,
)

private fun missingLooks(draft: PlannerDraft, byId: Map<String, DiscoveryPoint>): MissingLooks {
    val sources = draft.selectedPoints.filter(PilgrimagePoint::isIncomplete).mapNotNull { point ->
        draft.scopedPointId(point.id)?.let(byId::get)?.let { source -> point to source }
    }
    val images = sources.filter { (point, _) -> point.imageUrl == null }
        .mapNotNull { (point, source) -> AnitabiImageReference.normalize(source.imageUrl)?.let { point.id to it } }.toMap()
    val names = sources.filter { (point, _) -> isNameMissing(point.name) }
        .mapNotNull { (point, source) -> source.loadedName?.let { point.id to it } }.toMap()
    val unknown = sources.filter { (point, source) ->
        source.imageMetadataVersion < DISCOVERY_IMAGE_METADATA_VERSION &&
            (point.imageUrl == null && point.id !in images || isNameMissing(point.name) && point.id !in names)
    }
    return MissingLooks(images, names, unknown.groupBy({ it.second.subjectId }, { it.second.id }).mapValues { it.value.toSet() })
}
