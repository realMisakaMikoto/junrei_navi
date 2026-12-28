package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.journal.DayStop
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.map.stopBitmap
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.hypot

/** Keep the numbered markers and tap targets on the very same day, including an empty one. */
@Composable
internal fun DayMarkers(map: MapLibreMap, stops: List<DayStop>, open: (List<Scene>) -> Unit) {
    if (stops.isEmpty()) return
    val density = LocalDensity.current
    val colors = routeColors()
    val icons = remember(stops.size, density, colors) {
        List(stops.size) { stopBitmap(it + 1, density, colors) }
    }
    val locations = remember(stops) { stops.map { it.scene.point.coordinate.run { LatLng(latitude, longitude) } } }
    val current by rememberUpdatedState(open)
    var revision by remember { mutableIntStateOf(0) }
    val radius = with(density) { 24.dp.toPx() }
    DisposableEffect(map, stops, radius) {
        val move = MapLibreMap.OnCameraMoveListener { revision++ }
        val idle = MapLibreMap.OnCameraIdleListener { revision++ }
        val click = MapLibreMap.OnMapClickListener { tap ->
            val projection = map.projection
            val at = projection.toScreenLocation(tap)
            val hits = locations.mapIndexedNotNull { i, location ->
                val p = projection.toScreenLocation(location)
                stops[i].scene.takeIf { hypot(at.x - p.x, at.y - p.y) <= radius }
            }
            if (hits.isNotEmpty()) current(hits)
            hits.isNotEmpty()
        }
        map.addOnCameraMoveListener(move)
        map.addOnCameraIdleListener(idle)
        map.addOnMapClickListener(click)
        onDispose {
            map.removeOnCameraMoveListener(move)
            map.removeOnCameraIdleListener(idle)
            map.removeOnMapClickListener(click)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        // Reading here only invalidates drawing during a pan, not the list or the sheet.
        @Suppress("UNUSED_EXPRESSION")
        revision
        val projection = map.projection
        for (i in locations.indices.reversed()) {
            val p = projection.toScreenLocation(locations[i])
            val icon = icons[i]
            drawContext.canvas.nativeCanvas.drawBitmap(icon, p.x - icon.width / 2f, p.y - icon.height / 2f, null)
        }
    }
}
