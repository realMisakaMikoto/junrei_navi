package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi

/** The three parts of one card layer, placed by the sheet scaffold. */
internal class LayerSlots(
    val header: @Composable ColumnScope.() -> Unit,
    val body: @Composable ColumnScope.() -> Unit,
    val footer: (@Composable ColumnScope.() -> Unit)? = null,
)

/** What every layer reads. Built once per screen composition. */
internal class LayerContext(
    val ui: HomeUi,
    val actions: HomeActions,
    val subjects: Map<Long, DiscoverySubject>,
    val toast: (String) -> Unit,
) {
    val discovery get() = ui.discovery
    val selectedIds: Set<String> get() = ui.selection.selectedPointIds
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
