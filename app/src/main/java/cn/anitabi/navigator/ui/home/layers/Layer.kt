package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeDataStatus
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.homeDataStatus
import cn.anitabi.navigator.ui.sheet.LIST_PEEK

/** The three parts of one card layer, placed by the sheet scaffold. */
internal class LayerSlots(
    val header: @Composable ColumnScope.() -> Unit,
    val body: @Composable ColumnScope.() -> Unit,
    val footer: (@Composable ColumnScope.() -> Unit)? = null,
    /** How much of the body a half-open card shows at least. */
    val leastBody: Dp = LIST_PEEK,
)

/** What every layer reads. Built once per screen composition. */
internal class LayerContext(
    val ui: HomeUi,
    val actions: HomeActions,
    val subjects: Map<Long, DiscoverySubject>,
    /** There is no room for buttons below the list, see [isTooLowForButtons]. */
    val isLow: Boolean = false,
    /** The card stands beside the map, not over it. */
    val isBeside: Boolean = false,
    /** Shared by the independently composed list and footer. */
    val workAreas: MutableMap<Long, String> = mutableMapOf(),
    val toast: (String) -> Unit,
) {
    val discovery get() = ui.discovery
    val selectedIds: Set<String> get() = ui.selection.selectedPointIds

    /** The places are still being read or fetched, so a work or a place that is not there may yet come. */
    val isLoading: Boolean get() = homeDataStatus(discovery.data) == HomeDataStatus.LOADING

    /** What a card is called while its work or place is not there. */
    val missingTitle: String get() = if (isLoading) CommonCopy.LOADING else WorkCopy.COULD_NOT_LOAD
}

/** The way on for a card whose work or place could not be loaded; its title says what is missing. */
internal fun LazyListScope.missingRow(ctx: LayerContext) {
    if (ctx.isLoading) return
    item(key = "missing") { OutlineButton(CommonCopy.RETRY, ctx.actions.onRefresh, rowMotion().fillMaxWidth().padding(top = Space.m)) }
}

/** Picks the layer for [panel]. */
internal fun layerSlots(ctx: LayerContext, panel: DiscoveryPanel): LayerSlots = when (panel) {
    DiscoveryPanel.Overview -> homeLayer(ctx)
    DiscoveryPanel.Search -> searchLayer(ctx)
    is DiscoveryPanel.Subject -> workLayer(ctx, panel.subjectId)
    is DiscoveryPanel.RemoteWork -> remoteWorkLayer(ctx, panel.subjectId)
    is DiscoveryPanel.Point -> pointLayer(ctx, panel.pointId)
    DiscoveryPanel.Overlap -> overlapLayer(ctx)
    DiscoveryPanel.Trip -> tripLayer(ctx)
    DiscoveryPanel.Trips -> tripsLayer(ctx)
    DiscoveryPanel.Shown -> shownLayer(ctx)
}
