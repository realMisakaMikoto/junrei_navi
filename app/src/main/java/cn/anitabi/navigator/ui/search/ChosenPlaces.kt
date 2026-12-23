package cn.anitabi.navigator.ui.search

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft

/**
 * The same trip with other [places]. Those that stay keep their order, and new ones join behind
 * them. The first place takes over from a start that was taken out and the last one from an end;
 * no place is ever both, so a trip with nowhere left to end is free to end anywhere.
 */
internal fun PlannerDraft.withPlaces(works: List<Anime>, shown: Anime, places: List<PilgrimagePoint>): PlannerDraft {
    val ids = places.map(PilgrimagePoint::id)
    val order = (manualOrderPointIds.filter(ids.toHashSet()::contains) + ids).distinct()
    val start = if (useCurrentLocation) null else startPointId?.takeIf { it in order } ?: order.firstOrNull()
    val end = fixedEndPointId?.takeIf { it in order && it != start } ?: order.lastOrNull { it != start }
    return copy(
        selectedAnimes = works,
        displayAnime = shown,
        selectedPoints = places,
        manualOrderPointIds = order,
        startPointId = start,
        fixedEndPointId = end,
        endPolicy = if (end == null && endPolicy == EndPolicy.FIXED) EndPolicy.OPEN else endPolicy,
    ).withValidEndpointOrder()
}
