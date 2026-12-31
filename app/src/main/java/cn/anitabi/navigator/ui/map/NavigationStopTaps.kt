package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/** A tie belongs to the marker drawn on top. Keep the others reachable by swiping. */
internal fun RouteMapContent.stopsAtTap(radius: Float, distance: (Int) -> Float): List<Int> {
    val levels = stopLevels()
    return stops.indices.mapNotNull { index ->
        distance(index).takeIf { it <= radius }?.let { index to it }
    }.sortedWith(compareBy<Pair<Int, Float>> { it.second }.thenByDescending { levels[it.first] })
        .map { it.first }
}

/** Listen to confirmed taps only. The map keeps handling drags, pinches and double taps. */
@Composable
internal fun NavigationStopTaps(map: StopProjection, content: RouteMapContent, onTap: (List<String>) -> Unit) {
    val select by rememberUpdatedState(onTap)
    val radius = with(LocalDensity.current) { 24.dp.toPx() }
    val stops = content.stops
    DisposableEffect(map, content, radius) {
        val remove = map.listen { at ->
            val hits = content.stopsAtTap(radius) { index ->
                map.project(stops[index].coordinate)?.let { hypot(at.x - it.x, at.y - it.y) }
                    ?: Float.POSITIVE_INFINITY
            }
            select(hits.map { stops[it].id })
            hits.isNotEmpty()
        }
        onDispose(remove)
    }
}
