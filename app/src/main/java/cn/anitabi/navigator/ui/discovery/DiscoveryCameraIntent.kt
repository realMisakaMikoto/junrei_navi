package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.targetZoom

/**
 * The view a locate that is still under way ends at, or null when there is none. Who leaves the map
 * in the middle of that flight finds this view when they are back, not some place on the way.
 */
internal fun DiscoveryUiState.locateDestination(): DiscoveryCameraPosition? {
    val locate = cameraCommand as? DiscoveryCameraCommand.Locate ?: return null
    return DiscoveryCameraPosition(
        center = locate.coordinate,
        zoom = locate.targetZoom(camera?.zoom ?: 0f),
        bearing = camera?.bearing ?: 0f,
    )
}

/** Without a move to the own position: it may no longer be shown. */
internal fun DiscoveryUiState.withoutLocate(): DiscoveryUiState =
    copy(cameraCommand = cameraCommand.takeUnless { it is DiscoveryCameraCommand.Locate })
