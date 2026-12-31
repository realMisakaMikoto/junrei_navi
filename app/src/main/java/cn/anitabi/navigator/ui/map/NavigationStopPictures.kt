package cn.anitabi.navigator.ui.map

import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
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
internal fun NavigationStopPictures(map: MapLibreMap, content: RouteMapContent) {
    val context = LocalContext.current
    val radius = with(LocalDensity.current) { 24.dp.toPx() }
    val stops = content.stops
    var opened by remember(stops) { mutableStateOf(emptyList<Int>()) }
    DisposableEffect(map, content, radius, context) {
        val click = MapLibreMap.OnMapClickListener { tap ->
            val projection = map.projection
            val at = projection.toScreenLocation(tap)
            val hits = content.stopsAtTap(radius) { index ->
                val point = stops[index].coordinate
                val screen = projection.toScreenLocation(LatLng(point.latitude, point.longitude))
                hypot(at.x - screen.x, at.y - screen.y)
            }
            val tapped = stops[hits.firstOrNull() ?: return@OnMapClickListener false]
            opened = hits.filter { index ->
                val point = stops[index]
                !point.imageUrl.isNullOrBlank() && (!tapped.imageUrl.isNullOrBlank() || point.coordinate == tapped.coordinate)
            }
            if (opened.isEmpty()) {
                Toast.makeText(context, "${tapped.name} · ${ImageCopy.NONE}", Toast.LENGTH_SHORT).show()
            }
            true
        }
        map.addOnMapClickListener(click)
        onDispose { map.removeOnMapClickListener(click) }
    }
    if (opened.isEmpty()) return
    var page by remember(opened) { mutableIntStateOf(0) }
    val index = opened[page]
    val point = stops[index]
    val caption = "第 ${content.firstNumber + index} 站 · ${point.name}"
    DiscoveryImageViewer(
        point.imageUrl.orEmpty(), caption, index = page, count = opened.size,
        onSelect = { page = it },
        actions = {
            Text(caption, Modifier.padding(Space.s), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        onClose = { opened = emptyList() },
    )
}
