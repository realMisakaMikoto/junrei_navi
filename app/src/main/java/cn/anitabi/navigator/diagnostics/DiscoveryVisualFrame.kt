package cn.anitabi.navigator.diagnostics

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapAdapter
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMarkerBitmap
import cn.anitabi.navigator.ui.discovery.map.ScreenRect

/** Main-only references to icons actually committed to the current SDK. Never serialized. */
internal data class DiscoveryVisualMarker(
    val displayCoordinate: GeoPoint,
    val icon: DiscoveryMarkerBitmap,
    val memberCount: Int,
    val isImage: Boolean,
)

/** A lone dot drawn into a tile, where a probe may expect its fill and ring. */
internal data class DiscoveryVisualDot(
    val displayCoordinate: GeoPoint,
    val colorArgb: Int,
    val radiusPx: Float,
    val strokePx: Float,
    val strokeColor: Int,
)

internal data class DiscoveryVisualFrame(
    val adapter: DiscoveryMapAdapter,
    val viewportToken: DiscoveryViewportToken?,
    val content: ScreenRect,
    val width: Int,
    val height: Int,
    val markers: List<DiscoveryVisualMarker>,
    /** Checked on Main again after asynchronous copying; input invalidation rejects old pixels. */
    val isCurrent: () -> Boolean,
    /** Lone dots in view; tile dots are not markers and have no icon of their own. */
    val dots: List<DiscoveryVisualDot> = emptyList(),
)
