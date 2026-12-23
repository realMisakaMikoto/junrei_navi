package cn.anitabi.navigator.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.ToastHost
import cn.anitabi.navigator.ui.design.toastMillis
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.layers.LayerContext
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.layerSlots
import cn.anitabi.navigator.ui.home.layers.withTripRow
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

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
        val height = maxHeight
        val wide = isSidePanel(maxWidth, height)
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
            overlay = { insets -> HomeOverlay(ui, actions, insets, wide, height, bearing) },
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
