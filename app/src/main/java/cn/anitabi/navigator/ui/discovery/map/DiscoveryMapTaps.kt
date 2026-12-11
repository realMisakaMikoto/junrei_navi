package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint

/** The closest zoom counts as reached a little early: SDKs stop just short of it. */
private const val MAX_ZOOM_EPSILON = .1f

/** A work cover opens the work; a highlighted place opens that place. */
internal fun DiscoveryMapSession.openMarker(markerId: String, events: DiscoveryMapEvents) {
    when (val target = discoveryMarkerTarget(markerId)) {
        is DiscoveryMarkerTarget.Work -> events.onSubjectClick(target.subjectId)
        is DiscoveryMarkerTarget.Place -> events.onPointClick(target.pointId)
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
) {
    val result = try { resolveTap(screen, displayPoints, density) }
    catch (_: RuntimeException) { return events.onUnavailable() }
    when (result) {
        is DiscoveryTapResult.Point -> events.onPointClick(result.id)
        is DiscoveryTapResult.Overlap -> events.onOverlapClick(result.ids)
        DiscoveryTapResult.None -> Unit
    }
}

private fun DiscoveryMapSession.resolveTap(screen: ScreenPoint, displayPoints: Map<String, GeoPoint>, density: Float): DiscoveryTapResult {
    val snapshot = dots.snapshot
    if (snapshot.size == 0) return DiscoveryTapResult.None
    val tap = map.fromScreen(screen) ?: return DiscoveryTapResult.None
    val camera = map.camera()
    val touchRadius = DISCOVERY_TAP_RADIUS_DP * density
    val worldPixels = worldPixels(worldPixelsAtZoomZero(density), camera.zoom)
    val project = map.projector()
    val candidates = discoveryTapCandidates(snapshot, tap.toWorld(), touchRadius, worldPixels).map { index ->
        val id = snapshot.ids[index]
        val display = displayPoints[id] ?: snapshot.worldAt(index).toGeo()
        DiscoveryTapCandidate(id, project(display), snapshot.rankAt(index), display)
    }
    val atClosestZoom = camera.zoom >= map.maxZoom - MAX_ZOOM_EPSILON
    // A dot drawn from a coarser tile can look slightly larger; one extra dp of slack covers it.
    val dotRadius = discoveryDotStyle(camera.zoom, density).outerRadiusPx + density
    return resolveDiscoveryTap(screen, candidates, dotRadius, touchRadius,
        overlapPx = if (atClosestZoom) DISCOVERY_TAP_OVERLAP_DP * density else 0f)
}
