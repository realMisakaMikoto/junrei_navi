package cn.anitabi.navigator.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.design.InkMenu
import cn.anitabi.navigator.ui.design.InkMenuItem
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.MapTool
import cn.anitabi.navigator.ui.design.mapToolSize
import cn.anitabi.navigator.ui.design.MapControls
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.ScopePill
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.SwitchRow
import cn.anitabi.navigator.ui.design.TripPill
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.rememberLast
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.map.showsMapRotation
import cn.anitabi.navigator.ui.sheet.SheetInsets

/** Room kept around a floating control for its shadow. */
private val FLOAT_INSET = Space.m

/** The trip capsule starts past the map's attribution mark, which sits in the same corner and must stay in view. */
private val PILL_START = 44.dp

/** What the text size does not change: the phone's bars, the card's handle, one row of its list and both map controls. */
private val FRAME_HEIGHT = 290.dp

/** What the header and the buttons of a half-open card take in the ordinary text size. They grow with the text. */
private val WORDS_HEIGHT = 200.dp

/**
 * Whether a half-open card can leave less of a window of [height] than two map controls take one
 * above the other, as it does in half of a split screen.
 */
internal fun isTooLowForTwoControls(height: Dp, fontScale: Float): Boolean = height < FRAME_HEIGHT + WORDS_HEIGHT * fontScale

/** What [count] floating things take one above the other that are [height] together: each needs room around it for its shadow. */
internal fun roomFor(height: Dp, count: Int = 1): Dp = height + FLOAT_INSET * (count + 1)

/**
 * What floats over the map: the pills and the map controls right above the card, the compass at the
 * top. All of them hide while the card covers the map, and each one where the [height] of the window
 * leaves no room for it between the status bar and the card, so none is cut or lies on another.
 * Each keeps [FLOAT_INSET] clear around itself inside the part that fades, so its shadow fades with it.
 */
@Composable
internal fun BoxScope.HomeOverlay(
    ui: HomeUi, actions: HomeActions, insets: SheetInsets, wide: Boolean, height: Dp, bearing: Float, areas: MapControlAreas,
    topOffset: Dp = 0.dp,
) {
    val density = LocalDensity.current
    val bottom = insets.liveBottom + (if (wide) Space.l else Space.m) - FLOAT_INSET
    val statusBar = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val free = if (insets.expanded) 0.dp else height - statusBar - bottom - topOffset
    // Beside the side panel nothing moves, and the room itself can decide. A card below the map would
    // make the controls turn over on its way, so there the window does.
    val tool = mapToolSize("定位")
    val vertical = tool.height * 2 + 1.dp
    val sideBySide = if (wide) roomFor(vertical) > free else
        isTooLowForTwoControls(height - (vertical - Size.touch * 2), density.fontScale)
    val controls = if (sideBySide) tool.height else vertical
    Row(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .padding(start = insets.start, end = insets.end, bottom = bottom)
            // What leaves because the card comes up rides on it, and is not squeezed meanwhile.
            .wrapContentHeight(Alignment.Bottom, unbounded = true),
        verticalAlignment = Alignment.Bottom,
    ) {
        // The controls are measured first, and the words of the pills take what they leave.
        Pills(ui, actions, free, Modifier.weight(1f), areas)
        LocateAndLayers(ui, actions, isShown = roomFor(controls) <= free, sideBySide, areas)
    }
    Compass(
        bearing,
        isShown = !ui.discovery.listMode && roomFor(controls + tool.height, count = 2) <= free,
        actions.onResetBearing,
        Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = insets.end, top = topOffset),
        areas,
    )
}

/**
 * The pills share the room between their shadows. The trip's takes the place next to the card, and
 * where only one fits the other gives way to it: the layers lead to what is shown as well.
 */
@Composable
private fun Pills(ui: HomeUi, actions: HomeActions, free: Dp, modifier: Modifier, areas: MapControlAreas) {
    val panel = ui.discovery.panel.current
    val places = ui.selection.selectedPointIds.size
    val trip = pillHeight(lines = 1)
    // In large text these words may need a second line.
    val scope = pillHeight(lines = if (isLargeText()) 2 else 1)
    val isTripShown = places > 0 && panel != DiscoveryPanel.Trip && roomFor(trip) <= free
    val roomWithScope = if (isTripShown) roomFor(trip + scope, count = 2) else roomFor(scope)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(-FLOAT_INSET)) {
        val room = Modifier.padding(start = PILL_START, top = FLOAT_INSET, end = FLOAT_INSET, bottom = FLOAT_INSET)
        CountPill(ui.discovery.scope.pinnedIds.size, panel != DiscoveryPanel.Shown && roomWithScope <= free) { shown ->
            ScopePill(ScopeCopy.pill(shown), actions.onOpenShown,
                room.testTag(TestTags.SCOPE_PILL).onGloballyPositioned(areas.reserve(TestTags.SCOPE_PILL)))
        }
        CountPill(places, isTripShown) { shown ->
            TripPill(TripCopy.pill(shown, ui.selection.personalCount, ui.selection.linkedRoute), actions.onOpenTrip,
                room.testTag(TestTags.TRIP_PILL).onGloballyPositioned(areas.reserve(TestTags.TRIP_PILL)))
        }
    }
}

/** How high a pill is with its words on this many [lines]. */
@Composable
private fun pillHeight(lines: Int): Dp {
    val line = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() }
    return maxOf(Size.touch, line * lines + Space.s * 2)
}

/** A pill for something counted, shown while there is any; it leaves still showing the last number. */
@Composable
private fun CountPill(count: Int, visible: Boolean, pill: @Composable (Int) -> Unit) {
    val shown = rememberLast(count.takeIf { it > 0 }) ?: count
    AnimatedVisibility(visible && count > 0, enter = Motion.popIn, exit = Motion.popOut) { pill(shown) }
}

@Composable
private fun LocateAndLayers(ui: HomeUi, actions: HomeActions, isShown: Boolean, sideBySide: Boolean, areas: MapControlAreas) {
    AnimatedVisibility(isShown, enter = Motion.popIn, exit = Motion.popOut) {
        Box(Modifier.padding(FLOAT_INSET)) {
            var layers by remember { mutableStateOf(false) }
            MapControls(
                HomeCopy.LOCATE, HomeCopy.LAYERS, actions.onLocate, { layers = true },
                locatingDescription = HomeCopy.LOCATING.takeIf { ui.discovery.locating },
                modifier = Modifier.onGloballyPositioned(areas.reserve(TestTags.MAP_LOCATE)),
                sideBySide = sideBySide,
            )
            InkMenu(expanded = layers, onDismissRequest = { layers = false }) { LayersMenu(ui, actions, close = { layers = false }) }
        }
    }
}

/** Turns the map north again; there while [bearing] says that it is not. */
@Composable
private fun Compass(bearing: Float, isShown: Boolean, onReset: () -> Unit, modifier: Modifier, areas: MapControlAreas) {
    val isTurned = showsMapRotation(bearing)
    AnimatedVisibility(isShown && isTurned, modifier, enter = Motion.popIn, exit = Motion.popOut) {
        MapTool(
            "朝北", HomeCopy.COMPASS, onReset,
            Modifier.padding(start = FLOAT_INSET, top = Space.s, end = FLOAT_INSET, bottom = FLOAT_INSET)
                .testTag(TestTags.MAP_COMPASS).onGloballyPositioned(areas.reserve(TestTags.MAP_COMPASS)),
        ) {
            // The needle points to north on screen.
            Icon(Icons.Rounded.Navigation, null, Modifier.size(Size.icon).rotate(-bearing), tint = LocalAppColors.current.ink)
        }
    }
}

@Composable
private fun LayersMenu(ui: HomeUi, actions: HomeActions, close: () -> Unit) {
    // The card that chooses the works may be the open one. Asked once, when the menu opens: a tap
    // on the entry opens that card, and the entry stays where it is while the menu fades away.
    val leadsToChoice = remember { ui.discovery.panel.current != DiscoveryPanel.Shown }
    Column(Modifier.width(280.dp).padding(vertical = Space.xs)) {
        Column(Modifier.padding(horizontal = Space.l)) {
            SwitchRow(HomeCopy.SHOW_SCREENSHOTS, ui.imagesEnabled, actions.onImagesEnabled)
            SwitchRow("放大地图显示地点截图", ui.scenePreviews, actions.onScenePreviews)
            SwitchRow(ScopeCopy.AUTO_SERIES, ui.discovery.autoSeries, actions.onAutoSeries, Modifier.testTag(TestTags.LAYERS_AUTO_SERIES))
        }
        if (leadsToChoice) InkMenuItem(ScopeCopy.CHOOSE, { close(); actions.onOpenShown() }, Modifier.testTag(TestTags.LAYERS_CHOOSE))
    }
}
