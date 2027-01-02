package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import cn.anitabi.navigator.ui.map.MapLibreRuntime
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.map.MapLibreMapView

internal fun interface DiscoveryMapHost {
    @Composable
    fun View(
        state: DiscoveryMapState,
        session: DiscoveryMapSession?,
        scene: DiscoveryMapScene,
        modifier: Modifier,
        events: State<DiscoveryMapEvents>,
        picking: Boolean,
    )
}

internal val LocalDiscoveryMapHost = staticCompositionLocalOf<DiscoveryMapHost> { MapLibreDiscoveryHost }

internal fun DiscoveryMapState.resize(w: Int, h: Int, events: DiscoveryMapEvents) {
    if (width != w || height != h) events.onViewportInvalidated(DiscoveryViewportInvalidation.LAYOUT)
    width = w
    height = h
}

internal object MapLibreDiscoveryHost : DiscoveryMapHost {
    @Composable
    override fun View(
        state: DiscoveryMapState,
        session: DiscoveryMapSession?,
        scene: DiscoveryMapScene,
        modifier: Modifier,
        events: State<DiscoveryMapEvents>,
        picking: Boolean,
    ) {
        val context = LocalContext.current
        val software = remember(context) { mutableStateOf(!MapLibreRuntime.isRendererSupported(context)) }
        if (software.value) {
            FlatDiscoveryMap(state, scene, modifier, events)
            return
        }
        val padding = scene.padding
        val density = scene.density
        val hidden = remember(state.viewport, padding, state.width, state.height, density) {
            val free = padding.free(state.width, state.height)
            buildList {
                add(android.graphics.RectF(0f, 0f, state.width.toFloat(), free.top))
                add(android.graphics.RectF(free.right - 66 * density, free.bottom - 150 * density, free.right, free.bottom))
                for (cover in state.viewport.avatars) with(cover.bounds) {
                    add(android.graphics.RectF(left, top, right, bottom))
                }
                for (picture in state.viewport.exposed) with(picture.bounds) {
                    add(android.graphics.RectF(left, top, right, bottom))
                }
                for (point in state.viewport.visible.take(60)) with(point.screen) {
                    val radius = 7 * density
                    add(android.graphics.RectF(x - radius, y - radius, x + radius, y + radius))
                }
            }
        }
        MapLibreMapView(
            darkTheme = scene.darkTheme,
            coveredNames = hidden,
            messagePadding = with(scene.fontDensity) {
                PaddingValues(start = padding.left.toDp(), top = padding.top.toDp(), end = padding.right.toDp(),
                    bottom = scene.creditBottom ?: padding.bottom.toDp())
            },
            creditObstacles = scene.controlAreas,
            creditArea = state.credits,
            modifier = modifier,
            onMapReady = { ready ->
                state.adapter = MapLibreDiscoveryMapAdapter(ready) { at, long -> state.pictureTap?.invoke(at, long) == true }
            },
            onStyleLoaded = { map, style ->
                (state.adapter as? MapLibreDiscoveryMapAdapter)?.attachIfCurrent(map, style)
            },
            onUnavailable = { software.value = true },
            onViewportSizeChanged = { w, h -> state.resize(w, h, events.value) },
            isPlaced = session?.isShown == true,
        )
    }
}
