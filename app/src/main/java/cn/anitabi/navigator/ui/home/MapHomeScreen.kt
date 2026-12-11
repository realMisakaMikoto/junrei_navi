package cn.anitabi.navigator.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.MapControls
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.SwitchRow
import cn.anitabi.navigator.ui.design.ToastCapsule
import cn.anitabi.navigator.ui.design.TripPill
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.home.layers.LayerContext
import cn.anitabi.navigator.ui.home.layers.layerSlots
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

private const val TOAST_MILLIS = 2_500L
private val WIDE_MIN_WIDTH = 840.dp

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
    val shownToast = toast ?: d.message
    LaunchedEffect(shownToast) {
        if (shownToast == null) return@LaunchedEffect
        delay(TOAST_MILLIS)
        if (toast != null) toast = null else actions.onMessageShown()
    }
    var bearing by remember { mutableFloatStateOf(0f) }
    val slots = layerSlots(LayerContext(ui, actions, subjects, toast = { toast = it }), panel)
    val holder = rememberSaveableStateHolder()
    BoxWithConstraints(
        modifier.fillMaxSize().testTag(TestTags.HOME).drawWithContent {
            drawContent()
            // Application shell draw commands only; native basemap rendering is a separate event.
            if (shellDrawn.compareAndSet(false, true)) trace.mark(DiscoveryLoadPhase.SHELL_DRAWN)
        },
    ) {
        val wide = maxWidth >= WIDE_MIN_WIDTH || maxWidth > maxHeight
        SheetScaffold(
            detent = d.panel.presentation.detent,
            onDetentChange = actions.onDetent,
            mediumRatio = SheetRatios.of(panel.layerKind()),
            wide = wide,
            layerKey = panel.key,
            background = { insets -> HomeMap(ui, actions, insets, { bearing = it }, mapContent) },
            header = { holder.SaveableStateProvider("${panel.key}:header") { slots.header(this) } },
            body = { holder.SaveableStateProvider(panel.key) { slots.body(this) } },
            footer = slots.footer,
            overlay = { insets -> HomeOverlay(ui, actions, insets, wide, bearing, shownToast) },
        )
    }
}

@Composable
private fun BoxScope.HomeOverlay(
    ui: HomeUi,
    actions: HomeActions,
    insets: SheetInsets,
    wide: Boolean,
    bearing: Float,
    toast: String?,
) {
    val d = ui.discovery
    val count = ui.selection.selectedPointIds.size
    // Floating controls sit just above the card and hide while it covers the map.
    if (wide || !insets.expanded) {
        val bottom = if (wide) Space.l else insets.liveBottom + Space.m
        if (count > 0 && d.panel.current != DiscoveryPanel.Trip) TripPill(
            TripCopy.pill(count), actions.onOpenTrip,
            Modifier.align(Alignment.BottomStart).padding(start = insets.start + Space.m, bottom = bottom).testTag(TestTags.TRIP_PILL),
        )
        Box(Modifier.align(Alignment.BottomEnd).padding(end = Space.m, bottom = bottom)) {
            var layers by remember { mutableStateOf(false) }
            MapControls(
                HomeCopy.LOCATE, HomeCopy.LAYERS, actions.onLocate, { layers = true },
                locatingDescription = HomeCopy.LOCATING.takeIf { d.locating },
            )
            DropdownMenu(expanded = layers, onDismissRequest = { layers = false }) { LayersMenu(ui, actions) }
        }
    }
    val rotated = bearing.mod(360f).let { it > 1f && it < 359f }
    if (rotated) Surface(
        shape = androidx.compose.foundation.shape.CircleShape,
        color = LocalAppColors.current.surface,
        shadowElevation = 2.dp,
        modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = Space.s, end = Space.m).testTag(TestTags.MAP_COMPASS),
    ) {
        Box(
            Modifier
                .size(Size.touch)
                .clickable(role = Role.Button, onClick = actions.onResetBearing)
                .semantics { contentDescription = HomeCopy.COMPASS },
            contentAlignment = Alignment.Center,
        ) {
            // The needle points to north on screen.
            Icon(Icons.Rounded.Navigation, null, Modifier.size(20.dp).rotate(-bearing), tint = LocalAppColors.current.ink)
        }
    }
    if (toast != null) ToastCapsule(
        toast,
        Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = Space.s, start = insets.start).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun LayersMenu(ui: HomeUi, actions: HomeActions) {
    val d = ui.discovery
    Column(Modifier.width(280.dp).padding(horizontal = Space.l, vertical = Space.xs)) {
        SwitchRow(HomeCopy.SHOW_SCREENSHOTS, ui.imagesEnabled, actions.onImagesEnabled)
        if (d.providerChoices.size > 1) Segmented(
            listOf(HomeCopy.REGION_OTHER, HomeCopy.REGION_CHINA),
            if (d.provider == MapProvider.AMAP) 1 else 0,
            { actions.onProvider(if (it == 1) MapProvider.AMAP else MapProvider.GOOGLE) },
        )
    }
}
