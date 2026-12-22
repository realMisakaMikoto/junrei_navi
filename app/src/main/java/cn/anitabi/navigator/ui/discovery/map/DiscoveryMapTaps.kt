package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint

/** The closest zoom counts as reached a little early: SDKs stop just short of it. */
private const val MAX_ZOOM_EPSILON = .1f

/**
 * A work cover opens the work. A highlighted place opens that place, or the list of all places on
 * its spot: the highlight covers their dots, so there is no other way to them.
 */
internal fun DiscoveryMapSession.openMarker(
    markerId: String,
    displayPoints: Map<String, GeoPoint>,
    density: Float,
    events: DiscoveryMapEvents,
) {
    when (val target = discoveryMarkerTarget(markerId)) {
        is DiscoveryMarkerTarget.Work -> events.onSubjectClick(target.subjectId)
        is DiscoveryMarkerTarget.Place -> open(events) { highlighted(target.pointId, displayPoints, density) }
        null -> Unit
    }
}

/**
 * A tap that hit no marker opens the dot under it. It is tested against the dots actually drawn,
 * so it works mid-zoom, mid-pan and while data refreshes, with no settled view needed.
 */
internal fun DiscoveryMapSession.openTap(
    screen: ScreenPoint,
    displayPoints: Map<String, GeoPoint>,
    density: Float,
    events: DiscoveryMapEvents,
) = open(events) { resolveTap(screen, displayPoints, density) }

private inline fun open(events: DiscoveryMapEvents, resolve: () -> DiscoveryTapResult) {
    val result = try { resolve() } catch (_: RuntimeException) { return events.onUnavailable() }
    when (result) {
        is DiscoveryTapResult.Point -> events.onPointClick(result.id)
        is DiscoveryTapResult.Overlap -> events.onOverlapClick(result.ids)
        DiscoveryTapResult.None -> Unit
    }
}

private fun DiscoveryMapSession.resolveTap(screen: ScreenPoint, displayPoints: Map<String, GeoPoint>, density: Float): DiscoveryTapResult {
    if (dots.snapshot.size == 0) return DiscoveryTapResult.None
    val tap = map.fromScreen(screen) ?: return DiscoveryTapResult.None
    val touchRadius = DISCOVERY_TAP_RADIUS_DP * density
    val dotRadius = discoveryDotStyle(map.camera().zoom, density).outerRadiusPx
    return resolveDiscoveryTap(screen, dotsNear(tap, displayPoints, density), dotRadius, touchRadius, overlapPx(density))
}

private fun DiscoveryMapSession.highlighted(pointId: String, displayPoints: Map<String, GeoPoint>, density: Float): DiscoveryTapResult {
    val spot = displayPoints[pointId] ?: return DiscoveryTapResult.Point(pointId)
    val rank = dots.snapshot.indexOf(pointId)?.let(dots.snapshot::rankAt) ?: 0
    val chosen = DiscoveryTapCandidate(pointId, map.project(spot), rank, spot)
    return placesAt(chosen, dotsNear(spot, displayPoints, density), overlapPx(density))
}

/** The dots drawn within a finger's reach of [spot], the nearest first. */
private fun DiscoveryMapSession.dotsNear(
    spot: GeoPoint,
    displayPoints: Map<String, GeoPoint>,
    density: Float,
): List<DiscoveryTapCandidate> {
    val snapshot = dots.snapshot
    val worldPixels = worldPixels(worldPixelsAtZoomZero(density), map.camera().zoom)
    val project = map.projector()
    return discoveryTapCandidates(snapshot, spot.toWorld(), DISCOVERY_TAP_RADIUS_DP * density, worldPixels).map { index ->
        val id = snapshot.ids[index]
        val display = displayPoints[id] ?: snapshot.worldAt(index).toGeo()
        DiscoveryTapCandidate(id, project(display), snapshot.rankAt(index), display)
    }
}

/** Dots this close cannot be told apart by zooming in, once the map is as close as it goes. */
private fun DiscoveryMapSession.overlapPx(density: Float): Float =
    if (map.camera().zoom >= map.maxZoom - MAX_ZOOM_EPSILON) DISCOVERY_TAP_OVERLAP_DP * density else 0f
