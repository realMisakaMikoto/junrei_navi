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
import cn.anitabi.navigator.ui.map.StopProjection
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.map.stopBitmap
import kotlin.math.hypot

/** Keep the numbered markers and tap targets on the very same day, including an empty one. */
@Composable
internal fun DayMarkers(map: StopProjection, stops: List<DayStop>, open: (List<Scene>) -> Unit) {
    if (stops.isEmpty()) return
    val density = LocalDensity.current
    val colors = routeColors()
    val icons = remember(stops.size, density, colors) {
        List(stops.size) { stopBitmap(it + 1, density, colors) }
    }
    val locations = remember(stops) { stops.map { it.scene.point.coordinate } }
    val current by rememberUpdatedState(open)
    val radius = with(density) { 24.dp.toPx() }
    DisposableEffect(map, stops, radius) {
        val remove = map.listen { at ->
            val hits = locations.mapIndexedNotNull { i, location ->
                val p = map.project(location) ?: return@mapIndexedNotNull null
                stops[i].scene.takeIf { hypot(at.x - p.x, at.y - p.y) <= radius }
            }
            if (hits.isNotEmpty()) current(hits)
            hits.isNotEmpty()
        }
        onDispose(remove)
    }
    Canvas(Modifier.fillMaxSize()) {
        // Reading here only invalidates drawing during a pan, not the list or the sheet.
        @Suppress("UNUSED_EXPRESSION")
        map.revision
        for (i in locations.indices.reversed()) {
            val p = map.project(locations[i]) ?: continue
            val icon = icons[i]
            drawContext.canvas.nativeCanvas.drawBitmap(icon, p.x - icon.width / 2f, p.y - icon.height / 2f, null)
        }
    }
}
