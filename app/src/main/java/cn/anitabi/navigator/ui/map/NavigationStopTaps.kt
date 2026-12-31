package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** A tie belongs to the marker drawn on top. Keep the others reachable by swiping. */
internal fun RouteMapContent.stopsAtTap(radius: Float, distance: (Int) -> Float): List<Int> {
    val levels = stopLevels()
    return stops.indices.mapNotNull { index ->
        distance(index).takeIf { it <= radius }?.let { index to it }
    }.sortedWith(compareBy<Pair<Int, Float>> { it.second }.thenByDescending { levels[it.first] })
        .map { it.first }
}

/** Listen to confirmed taps only. MapLibre keeps handling drags, pinches and double taps. */
@Composable
internal fun NavigationStopTaps(map: MapLibreMap, content: RouteMapContent, onTap: (List<String>) -> Unit) {
    val select by rememberUpdatedState(onTap)
    val radius = with(LocalDensity.current) { 24.dp.toPx() }
    val stops = content.stops
    DisposableEffect(map, content, radius) {
        val click = MapLibreMap.OnMapClickListener { tap ->
            val projection = map.projection
            val at = projection.toScreenLocation(tap)
            val hits = content.stopsAtTap(radius) { index ->
                val point = stops[index].coordinate
                val screen = projection.toScreenLocation(LatLng(point.latitude, point.longitude))
                hypot(at.x - screen.x, at.y - screen.y)
            }
            select(hits.map { stops[it].id })
            hits.isNotEmpty()
        }
        map.addOnMapClickListener(click)
        onDispose { map.removeOnMapClickListener(click) }
    }
}
