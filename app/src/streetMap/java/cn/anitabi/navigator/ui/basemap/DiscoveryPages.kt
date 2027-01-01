package cn.anitabi.navigator.ui.basemap

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.map.*

/** Keeps commands, selected IDs, photographs and the spatial index above the texture handshake. */
internal object DiscoveryPages : DiscoveryMapHost {
    @Composable
    override fun View(
        state: DiscoveryMapState,
        session: DiscoveryMapSession?,
        scene: DiscoveryMapScene,
        modifier: Modifier,
        events: State<DiscoveryMapEvents>,
        picking: Boolean,
    ) {
        val controls = pageControls() ?: return
        // Text scaling changes marker art, never the camera or the texture.
        val overlay = remember(state, scene.density) {
            DiscoveryPageOverlay(state, scene.density, scene.darkTheme)
        }
        val host = rememberPage(controls, overlay, scene.startCamera?.restoredDiscoveryView() ?: INITIAL_OVERVIEW,
            onPosition = { (state.adapter as? PageDiscoveryAdapter)?.moved() },
            onStatus = { (state.adapter as? PageDiscoveryAdapter)?.rendered(it) })
        SideEffect {
            overlay.theme(scene.darkTheme)
            host.theme(scene.darkTheme)
        }
        val adapter = remember(host) {
            PageDiscoveryAdapter(host, overlay, scene.density) {
                state.generation.invalidate()
                events.value.onViewportInvalidated(DiscoveryViewportInvalidation.MAP_LIFECYCLE)
            }
        }
        DisposableEffect(adapter) {
            overlay.owner = host
            state.adapter = adapter
            onDispose {
                if (state.adapter === adapter) state.adapter = null
                adapter.close()
            }
        }
        val active = if (picking) Scene.PICK_EMPTY else Scene.DISCOVERY
        val settings = if (state.width > 0 && state.height > 0) {
            val padding = DiscoveryMapLayout(scene.padding, state.width, state.height).viewportInsets()
            val id = scene.focusedPointId ?: scene.selectedIds.singleOrNull()
            val anchor = id?.let { state.displayPoints[it] }?.let { PilgrimagePoint(id, id, it) }
            val flags = controls.settings(active, padding)
            flags.copy(
                layersReady = picking || state.index?.key == scene.indexKey && session?.dotIndex == scene.indexKey,
                anchor = anchor,
                cardMoving = !scene.isCardSettled,
            )
        } else null
        PageSurface(controls, host, settings, modifier, scene.controlAreas) {
            state.resize(it.width, it.height, events.value)
        }
    }
}
