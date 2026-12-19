package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import cn.anitabi.navigator.ui.map.RingVertex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/** How much of the map's own colours is taken away outside the rings; names and roads stay readable. */
internal const val OUTLINE_VEIL_OPACITY = 0.45f
internal const val OUTLINE_LINE_DP = 3f
internal const val OUTLINE_CASING_DP = 6f
internal const val OUTLINE_CASING_OPACITY = 0.85f

private const val DATE_LINE = 180.0
private const val WORLD_TOP = 85.0511

/** Keeps a hole clear of the veil's own edge, where it would be no hole any more. */
private const val EDGE_INSET = 1e-6

/**
 * Rings the areas of the places on the map while only some works are shown. It waits for the dots
 * of the current works: until their index is there, the last rings stay, or none.
 */
@Composable
internal fun DiscoveryOutlineEffect(state: DiscoveryMapState, session: DiscoveryMapSession?, scene: DiscoveryMapScene) {
    val indexReady = state.index?.key == scene.indexKey
    val color = scene.outlineColorArgb
    LaunchedEffect(session, indexReady, state.displayPoints, color, scene.darkTheme) {
        val map = session?.map ?: return@LaunchedEffect
        if (color != null && !indexReady) return@LaunchedEffect
        val places = state.displayPoints.values
        val rings = if (color == null) emptyList() else withContext(Dispatchers.Default) { discoveryOutline(places) }
        // Decoration only: a style that is just being replaced gets the rings when it is attached.
        runCatching { map.setOutline(rings, color, scene.darkTheme) }
    }
}

/** The ring lines as map data. */
internal fun outlineLines(rings: List<List<RingVertex>>): FeatureCollection =
    FeatureCollection.fromFeatures(rings.map { ring -> Feature.fromGeometry(LineString.fromLngLats(ring.points())) })

/** The world with the [rings] cut out of it; nothing without rings. */
internal fun outlineVeil(rings: List<List<RingVertex>>): FeatureCollection {
    if (rings.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
    val world = listOf(
        RingVertex(-WORLD_TOP, -DATE_LINE), RingVertex(-WORLD_TOP, DATE_LINE),
        RingVertex(WORLD_TOP, DATE_LINE), RingVertex(WORLD_TOP, -DATE_LINE), RingVertex(-WORLD_TOP, -DATE_LINE),
    )
    val holes = rings.flatMap(::cutAtDateLine)
    return FeatureCollection.fromFeatures(listOf(
        Feature.fromGeometry(Polygon.fromLngLats(listOf(world.points()) + holes.map { it.points() })),
    ))
}

/** [ring] inside the one world the veil covers: in two pieces when it crosses the date line. */
internal fun cutAtDateLine(ring: List<RingVertex>): List<List<RingVertex>> {
    val west = ring.clipped { DATE_LINE - EDGE_INSET - it.longitude }
    val east = ring.clipped { it.longitude - (DATE_LINE + EDGE_INSET) }.map { it.copy(longitude = it.longitude - 2 * DATE_LINE) }
    return listOf(west, east).filter { it.isNotEmpty() }
}

/** The part of a closed ring where [inside] is not negative; [inside] has to grow evenly along a line. */
private fun List<RingVertex>.clipped(inside: (RingVertex) -> Double): List<RingVertex> {
    val kept = zipWithNext().flatMap { (from, to) ->
        val start = inside(from)
        val end = inside(to)
        val crossing = if ((start < 0) == (end < 0)) null else between(from, to, start / (start - end))
        listOfNotNull(from.takeIf { start >= 0 }, crossing)
    }
    return if (kept.size < 3) emptyList() else kept + kept.first()
}

private fun between(from: RingVertex, to: RingVertex, share: Double) = RingVertex(
    from.latitude + (to.latitude - from.latitude) * share,
    from.longitude + (to.longitude - from.longitude) * share,
)

private fun List<RingVertex>.points(): List<Point> = map { Point.fromLngLat(it.longitude, it.latitude) }
