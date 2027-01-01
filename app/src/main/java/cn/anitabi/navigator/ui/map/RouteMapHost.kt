package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.ScreenRect

/** Kept above a change of renderer. No service, journey store or routing client is passed to a map. */
internal class RoutePage(
    val content: RouteMapContent,
    val guidance: MapGuidance?,
    val room: RouteRoom,
    val padding: PaddingValues,
    val last: LastCamera,
    val customStops: Boolean,
    val selectedStopId: String?,
    val location: State<GeoPoint?>,
    val heading: State<Float?>,
    val onSize: (IntSize) -> Unit,
    val onMoved: () -> Unit,
    val onBearing: (Float) -> Unit,
    val creditObstacles: List<ScreenRect>,
) {
    // The outer pointer observer sees a second finger before AndroidView can reject
    // it. A suspended deck must not cancel follow or switch the preview to free look.
    var acceptsFingers: () -> Boolean = { true }

    fun movedTo(position: RoutePose, placed: Boolean) {
        onBearing(position.bearing.toFloat())
        if (placed) last.position = position
    }
}

/** A null source is still being checked. Never advertise a route on an unverified map. */
internal class RouteView(val session: RouteMapSession, val stops: StopProjection?, val baiduTiles: Boolean? = false)

internal fun interface RouteMapHost {
    @Composable
    fun render(page: RoutePage, modifier: Modifier): RouteView?
}

internal val LocalRouteMapHost = staticCompositionLocalOf<RouteMapHost> { cn.anitabi.navigator.ui.basemap.appRouteMaps }
