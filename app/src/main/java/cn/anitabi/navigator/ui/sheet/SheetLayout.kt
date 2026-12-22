package cn.anitabi.navigator.ui.sheet

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Whether the card stands beside the map instead of below it. Half a split screen is often wider
 * than it is high and still too narrow for a panel and a map side by side.
 */
internal fun isSidePanel(width: Dp, height: Dp): Boolean =
    width >= ALWAYS_BESIDE_WIDTH || (width > height && width >= PANEL_AND_MAP_WIDTH)

private val ALWAYS_BESIDE_WIDTH = 840.dp
private val PANEL_AND_MAP_WIDTH = 560.dp
