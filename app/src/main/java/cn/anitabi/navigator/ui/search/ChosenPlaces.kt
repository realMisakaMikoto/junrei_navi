package cn.anitabi.navigator.ui.search

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.data.repository.scopedPilgrimagePointId
import java.util.UUID

/**
 * The same trip with other [places]. Those that stay keep their order, and new ones join behind
 * them. The first place takes over from a start that was taken out and the last one from an end;
 * no place is ever both, so a trip with nowhere left to end is free to end anywhere.
 */
internal fun PlannerDraft.withPlaces(works: List<Anime>, shown: Anime, places: List<PilgrimagePoint>): PlannerDraft {
    val ids = places.map(PilgrimagePoint::id)
    val order = (manualOrderPointIds.map(::withWork).filter(ids.toHashSet()::contains) + ids).distinct()
    val start = if (useCurrentLocation || manualOrigin != null) null else startPointId?.let(::withWork)?.takeIf { it in order } ?: order.firstOrNull()
    val end = fixedEndPointId?.let(::withWork)?.takeIf { it in order && it != start } ?: order.lastOrNull { it != start }
    return copy(
        selectedAnimes = works,
        displayAnime = shown,
        selectedPoints = places,
        // Changing the set in the general map creates a separate route, not edits to a journal day.
        schedule = schedule?.takeIf { hasPlaces(places) },
        manualOrderPointIds = order,
        startPointId = start,
        fixedEndPointId = end,
        endPolicy = if (end == null && endPolicy == EndPolicy.FIXED) EndPolicy.OPEN else endPolicy,
    ).withValidEndpointOrder()
}

/** Whether [places] are just those of this draft, whatever it calls them and their works. */
internal fun PlannerDraft.hasPlaces(places: List<PilgrimagePoint>): Boolean =
    selectedPoints.associate { withWork(it.id) to it.coordinate } == places.associate { it.id to it.coordinate }

/** Trips and drafts of one work from before v0.3 name their places without it. */
private fun PlannerDraft.withWork(pointId: String): String =
    if ("::" in pointId) pointId else scopedPilgrimagePointId(selectedAnimes.first().subjectId, pointId)

/**
 * The settings of a saved trip for a new one: its draft only shows that trip, which stays as it is.
 * A trip that did not begin at one of its places begins where the user is again. Planned again on
 * the way, it no longer names the place it began at, or names another one at that very spot.
 */
internal fun PlannerDraft.asNewTrip(): PlannerDraft {
    val atStart = selectedPoints.filter { it.coordinate == savedStart }.mapTo(hashSetOf(), PilgrimagePoint::id)
    val start = manualOrderPointIds.firstOrNull(atStart::contains)
    return copy(
        draftId = UUID.randomUUID().toString(),
        startPointId = start,
        useCurrentLocation = start == null,
        savedStart = null,
        manualOrigin = null,
        sourceTourId = null,
        generatedTourId = null,
    )
}
