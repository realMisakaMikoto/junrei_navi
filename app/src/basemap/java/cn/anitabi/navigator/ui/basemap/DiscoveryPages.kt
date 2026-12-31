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
        val controls = LocalPageControls.current
        val overlay = remember(state, scene.fontDensity, scene.darkTheme) {
            DiscoveryPageOverlay(state, scene.density, scene.darkTheme)
        }
        val host = rememberPage(overlay, scene.startCamera ?: INITIAL_OVERVIEW,
            onPosition = { (state.adapter as? PageDiscoveryAdapter)?.moved() },
            onStatus = { (state.adapter as? PageDiscoveryAdapter)?.rendered(it) })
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
                enabled = flags.enabled && (session?.dotRevision ?: 0) > 0,
                anchor = anchor,
                cardMoving = !scene.isCardSettled,
            )
        } else null
        PageSurface(host, settings, modifier) { state.resize(it.width, it.height, events.value) }
    }
}
