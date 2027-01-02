package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint

/** A country-scale group should narrow the search before opening a list of thousands of shots. */
internal fun DiscoveryMapSession.openGroup(
    group: DiscoveryCluster, displayPoints: Map<String, GeoPoint>, events: DiscoveryMapEvents,
) {
    val at = displayPoints[group.anchor.id] ?: return
    val zoom = map.camera().zoom
    when {
        group.ids.size == 1 -> events.onPointClick(group.anchor.id)
        group.ids.size <= group.listLimit || zoom >= map.maxZoom - .1f -> {
            val snapshot = dots.snapshot
            events.onOverlapClick(group.ids.sortedByDescending { id -> snapshot.indexOf(id)?.let(snapshot::rankAt) ?: 0 })
        }
        else -> {
            events.onManualMove()
            map.animate(at, minOf(zoom + 2.5f, map.maxZoom), 300, onFinish = {}, onCancel = {})
        }
    }
}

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
    val touchRadius = DISCOVERY_TAP_RADIUS_DP * density
    val dotRadius = discoveryDotStyle(map.camera().zoom, density).outerRadiusPx
    val frame = map.screenDots
    val candidates = if (frame != null) {
        if (frame.snapshot !== dots.snapshot) return DiscoveryTapResult.None
        frame.points
    } else {
        val tap = map.fromScreen(screen) ?: return DiscoveryTapResult.None
        dotsNear(tap, displayPoints, density)
    }
    return resolveDiscoveryTap(screen, candidates, dotRadius, touchRadius, overlapPx(density))
}

private fun DiscoveryMapSession.highlighted(pointId: String, displayPoints: Map<String, GeoPoint>, density: Float): DiscoveryTapResult {
    map.screenDots?.let { frame ->
        if (frame.snapshot !== dots.snapshot) return DiscoveryTapResult.None
        val chosen = frame.byId[pointId] ?: return DiscoveryTapResult.None
        return placesAt(chosen, frame.points, overlapPx(density))
    }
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
    val indices = discoveryTapCandidates(snapshot, spot.toWorld(), DISCOVERY_TAP_RADIUS_DP * density, worldPixels, Int.MAX_VALUE)
    // A finger may cover more than 32 places. On the flat global map a dense group needs only one
    // measured projection, without dropping the rest of a stack or issuing thousands of SDK calls.
    val project = if (indices.size > DISCOVERY_TAP_CANDIDATE_LIMIT && map.camera().tilt == 0f) flatProjector(density)
        else map.projector()
    return indices.map { index ->
        val id = snapshot.ids[index]
        val display = displayPoints[id] ?: snapshot.worldAt(index).toGeo()
        DiscoveryTapCandidate(id, project(display), snapshot.rankAt(index), display)
    }
}

/** Tapping overlapping street dots offers the list at the current scale. */
private fun DiscoveryMapSession.overlapPx(density: Float): Float =
    maxOf(DISCOVERY_TAP_OVERLAP_DP * density, discoveryDotStyle(map.camera().zoom, density).outerRadiusPx * 1.5f)
