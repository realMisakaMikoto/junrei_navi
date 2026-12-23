package cn.anitabi.navigator.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.design.InkMenu
import cn.anitabi.navigator.ui.design.InkMenuItem
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.MapButton
import cn.anitabi.navigator.ui.design.MapControls
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.ScopePill
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.SwitchRow
import cn.anitabi.navigator.ui.design.ToastHost
import cn.anitabi.navigator.ui.design.TripPill
import cn.anitabi.navigator.ui.design.rememberLast
import cn.anitabi.navigator.ui.design.toastMillis
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.layers.LayerContext
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.layerSlots
import cn.anitabi.navigator.ui.home.layers.withTripRow
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

/** Room kept around a floating control for its shadow. */
private val FLOAT_INSET = Space.m

/** The trip capsule starts past the map's attribution mark, which sits in the same corner and must stay in view. */
private val PILL_START = 44.dp

/** Full-screen map with one persistent card. Pure UI: state in, actions out. */
@Composable
fun MapHomeScreen(
    ui: HomeUi,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    mapContent: (@Composable (Modifier) -> Unit)? = null,
) {
    val d = ui.discovery
    val panel = d.panel.current
    BackHandler(d.panel.canGoBack, actions.onBack)
    val trace = LocalDiscoveryTrace.current
    val shellDrawn = remember { AtomicBoolean(false) }
    DisposableEffect(Unit) {
        trace.mark(DiscoveryLoadPhase.DISCOVERY_ENTER)
        onDispose { }
    }
    val subjects = remember(d.data.snapshot?.subjects) { d.data.snapshot?.subjects.orEmpty().associateBy { it.id } }
    var toast by remember { mutableStateOf<String?>(null) }
    val shownToast = toast ?: d.message ?: ui.selection.errorMessage
    LaunchedEffect(shownToast) {
        if (shownToast == null) return@LaunchedEffect
        delay(toastMillis(shownToast))
        when {
            toast != null -> toast = null
            d.message != null -> actions.onMessageShown()
            else -> actions.onSelectionMessageShown()
        }
    }
    var bearing by remember { mutableFloatStateOf(0f) }
    val holder = rememberSaveableStateHolder()
    val layer = layerSlots(LayerContext(ui, actions, subjects, toast = { toast = it }), panel)
    BoxWithConstraints(
        modifier.fillMaxSize().testTag(TestTags.HOME).drawWithContent {
            drawContent()
            // Application shell draw commands only; native basemap rendering is a separate event.
            if (shellDrawn.compareAndSet(false, true)) trace.mark(DiscoveryLoadPhase.SHELL_DRAWN)
        },
    ) {
        val wide = isSidePanel(maxWidth, maxHeight)
        OpenForTyping(isTyping = panel == DiscoveryPanel.Search && !wide && isKeyboardUp(), actions.onDetent)
        val inTrip = if (showsTripRow(d.panel, wide)) ui.selection.selectedPointIds.size else 0
        val slots = savedLayer(holder, panel.key, layer.withTripRow(inTrip, actions.onOpenTrip))
        val onDrag = {
            actions.onManualMove()
            if (makesWayForDrag(d.panel, wide)) actions.onDetent(PanelDetent.COLLAPSED)
        }
        SheetScaffold(
            detent = d.panel.presentation.detent,
            onDetentChange = actions.onDetent,
            mediumRatio = SheetRatios.of(panel.layerKind()),
            wide = wide,
            layerKey = panel.key,
            layerDepth = d.panel.stack.size,
            background = { insets -> HomeMap(ui, actions, insets, { bearing = it }, onDrag, mapContent) },
            header = slots.header,
            body = slots.body,
            footer = slots.footer,
            overlay = { insets -> HomeOverlay(ui, actions, insets, wide, bearing) },
            message = { insets ->
                val free = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(start = insets.start, end = insets.end)
                ToastHost(shownToast, free, inset = Space.s)
            },
        )
    }
}

/**
 * [slots] with what each part remembers kept under [key], so a layer comes back as it was left.
 * Not a composable on purpose: the card draws the layer that is leaving from the parts it was
 * last given, and only parts made outside composition still belong to that layer by then.
 */
private fun savedLayer(holder: SaveableStateHolder, key: String, slots: LayerSlots) = LayerSlots(
    header = { holder.SaveableStateProvider("$key:header") { slots.header(this) } },
    body = { holder.SaveableStateProvider(key) { slots.body(this) } },
    footer = slots.footer,
)

@Composable
private fun BoxScope.HomeOverlay(
    ui: HomeUi,
    actions: HomeActions,
    insets: SheetInsets,
    wide: Boolean,
    bearing: Float,
) {
    val d = ui.discovery
    val count = ui.selection.selectedPointIds.size
    // Floating controls sit just above the card and hide while it covers the map. Each keeps
    // [FLOAT_INSET] clear around itself inside the part that fades, so its shadow fades with it.
    val afloat = wide || !insets.expanded
    val bottom = insets.liveBottom + if (wide) Space.l else Space.m
    val pinned = d.scope.pinnedIds.size
    // The pills share the room between their shadows, and the trip's takes the place next to the card.
    Column(
        Modifier.align(Alignment.BottomStart).padding(start = insets.start, bottom = bottom - FLOAT_INSET),
        verticalArrangement = Arrangement.spacedBy(-FLOAT_INSET),
    ) {
        val room = Modifier.padding(start = PILL_START, top = FLOAT_INSET, end = FLOAT_INSET, bottom = FLOAT_INSET)
        CountPill(pinned, visible = afloat && d.panel.current != DiscoveryPanel.Shown) { shown ->
            ScopePill(ScopeCopy.pill(shown), actions.onOpenShown, room.testTag(TestTags.SCOPE_PILL))
        }
        CountPill(count, visible = afloat && d.panel.current != DiscoveryPanel.Trip) { shown ->
            TripPill(TripCopy.pill(shown), actions.onOpenTrip, room.testTag(TestTags.TRIP_PILL))
        }
    }
    AnimatedVisibility(afloat, Modifier.align(Alignment.BottomEnd), enter = Motion.popIn, exit = Motion.popOut) {
        Box(Modifier.padding(start = FLOAT_INSET, top = FLOAT_INSET, end = insets.end + FLOAT_INSET, bottom = bottom)) {
            var layers by remember { mutableStateOf(false) }
            MapControls(
                HomeCopy.LOCATE, HomeCopy.LAYERS, actions.onLocate, { layers = true },
                locatingDescription = HomeCopy.LOCATING.takeIf { d.locating },
            )
            InkMenu(expanded = layers, onDismissRequest = { layers = false }) { LayersMenu(ui, actions, close = { layers = false }) }
        }
    }
    val rotated = !d.listMode && bearing.mod(360f).let { it > 1f && it < 359f }
    AnimatedVisibility(
        visible = rotated,
        modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = insets.end),
        enter = Motion.popIn,
        exit = Motion.popOut,
    ) {
        MapButton(
            HomeCopy.COMPASS, actions.onResetBearing,
            Modifier.padding(start = FLOAT_INSET, top = Space.s, end = FLOAT_INSET, bottom = FLOAT_INSET).testTag(TestTags.MAP_COMPASS),
        ) {
            // The needle points to north on screen.
            Icon(Icons.Rounded.Navigation, null, Modifier.size(20.dp).rotate(-bearing), tint = LocalAppColors.current.ink)
        }
    }
}

/** A pill for something counted, shown while there is any; it leaves still showing the last number. */
@Composable
private fun CountPill(count: Int, visible: Boolean, pill: @Composable (Int) -> Unit) {
    val shown = rememberLast(count.takeIf { it > 0 }) ?: count
    AnimatedVisibility(visible && count > 0, enter = Motion.popIn, exit = Motion.popOut) { pill(shown) }
}

@Composable
private fun LayersMenu(ui: HomeUi, actions: HomeActions, close: () -> Unit) {
    // The card that chooses the works may be the open one. Asked once, when the menu opens: a tap
    // on the entry opens that card, and the entry stays where it is while the menu fades away.
    val leadsToChoice = remember { ui.discovery.panel.current != DiscoveryPanel.Shown }
    Column(Modifier.width(280.dp).padding(vertical = Space.xs)) {
        Column(Modifier.padding(horizontal = Space.l)) {
            SwitchRow(HomeCopy.SHOW_SCREENSHOTS, ui.imagesEnabled, actions.onImagesEnabled)
            SwitchRow(ScopeCopy.AUTO_SERIES, ui.discovery.autoSeries, actions.onAutoSeries, Modifier.testTag(TestTags.LAYERS_AUTO_SERIES))
        }
        if (leadsToChoice) InkMenuItem(ScopeCopy.CHOOSE, { close(); actions.onOpenShown() }, Modifier.testTag(TestTags.LAYERS_CHOOSE))
    }
}
