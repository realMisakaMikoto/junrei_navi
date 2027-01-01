package cn.anitabi.navigator.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.diagnostics.LocalDiscoveryTrace
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.ToastHost
import cn.anitabi.navigator.ui.design.toastMillis
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryPanelState
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.layers.LayerContext
import cn.anitabi.navigator.ui.home.layers.HomeHeader
import cn.anitabi.navigator.ui.home.layers.MapWorks
import cn.anitabi.navigator.ui.home.layers.OngoingRow
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.isTooLowForButtons
import cn.anitabi.navigator.ui.home.layers.layerSlots
import cn.anitabi.navigator.ui.home.layers.withTripRow
import cn.anitabi.navigator.ui.journal.JournalMap
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.MainTabs
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

/** Keep one discovery map across the open canvas, search results and place sheets. */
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
    val subjects = remember(d.data.snapshot?.subjects) { d.data.snapshot?.subjects.orEmpty().associateBy { it.id } }
    val toast = remember { mutableStateOf<String?>(null) }
    val message = shownMessage(ui, actions, toast)
    var bearing by remember { mutableFloatStateOf(0f) }
    val holder = rememberSaveableStateHolder()
    val controls = remember { MapControlAreas() }
    val book = LocalBook.current
    var discovering by rememberSaveable { mutableStateOf(false) }
    // Journal maps replace this slot without changing the navigation entry. Preserve
    // just each open page's saveable camera, look and card while a picker covers it.
    val maps = rememberSaveableStateHolder()
    val known = remember { mutableSetOf<String>() }
    val open = book?.pages?.stack.orEmpty().filter { it is Page.Day || it is Page.Pick }.map { it.key }
    SideEffect {
        (known - open.toSet()).forEach(maps::removeState)
        known.retainAll(open)
        known.addAll(open)
    }
    val covered = book?.active != null && book.active !== book.mapPage && !book.pages.pinning
    val semantics = if (covered) Modifier.clearAndSetSemantics {} else Modifier
    BoxWithConstraints(modifier.fillMaxSize().then(semantics).testTag(TestTags.HOME).tracingTheStart()) {
        val height = maxHeight
        val wide = isSidePanel(maxWidth, height)
        val page = book?.mapPage
        if (book != null && page != null) {
            if (book.pages.pinning) JournalMap(book, page, ui, wide, mapContent)
            else maps.SaveableStateProvider(page.key) { JournalMap(book, page, ui, wide, mapContent) }
            return@BoxWithConstraints
        }
        val overview = book != null && panel == DiscoveryPanel.Overview && !d.listMode
        val freeMap = overview && !discovering
        val density = LocalDensity.current
        var top by remember { mutableStateOf(68.dp) }
        var searchHeight by remember { mutableStateOf(68.dp) }
        var bottom by remember { mutableStateOf(76.dp) }
        BackHandler(overview && discovering) { discovering = false }
        BackHandler(isLoweredByBack(d.panel, wide) && !freeMap) { actions.onDetent(PanelDetent.HALF) }
        OpenForTyping(isTyping = panel == DiscoveryPanel.Search && !wide && isKeyboardUp(), actions.onDetent)
        val isLow = isTooLowForButtons(height, wide, LocalDensity.current.fontScale)
        val layer = layerSlots(LayerContext(ui, actions, subjects, isLow, isBeside = wide, toast = { toast.value = it }), panel)
        val inTrip = if (showsTripRow(d.panel, wide)) ui.selection.selectedPointIds.size else 0
        val visible = if (overview && discovering) LayerSlots(
            header = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("发现", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = LocalAppColors.current.ink)
                    IconAction(Icons.Rounded.Close, "回到地图", { discovering = false })
                }
            }, body = layer.body,
        ) else layer
        val slots = savedLayer(holder, panel.key, visible.withTripRow(inTrip, actions.onOpenTrip))
        val onDrag = { actions.mapDragged(d.panel, wide) }
        val drawMap by rememberUpdatedState<@Composable (SheetInsets) -> Unit> { insets ->
            // Counting the works in view must not change the viewport that produced those counts.
            val mapTop = if (ui.ongoing == null) searchHeight else top
            HomeMap(ui, actions, insets, { bearing = it }, onDrag, mapContent, controls, if (freeMap) mapTop else 0.dp)
        }
        val map = remember { movableContentOf<SheetInsets> { drawMap(it) } }
        val special = book?.pages?.let { it.offline != null || it.onMap != null || it.pinning } == true
        val tabs = book != null && (panel == DiscoveryPanel.Overview || panel == DiscoveryPanel.Search) && !isKeyboardUp()
        if (freeMap) {
            val bars = WindowInsets.safeDrawing.asPaddingValues()
            val direction = LocalLayoutDirection.current
            val base = bars.calculateBottomPadding() + if (tabs) bottom else 0.dp
            val insets = SheetInsets(base, base, bars.calculateStartPadding(direction), false, panel.key,
                bars.calculateEndPadding(direction))
            map(insets)
            HomeOverlay(ui, actions, insets, wide, height, bearing, controls, top)
            if (!special) Column(
                Modifier.align(Alignment.TopCenter).padding(bars).widthIn(max = 620.dp).fillMaxWidth()
                    .onSizeChanged { top = with(density) { it.height.toDp() } }
                    .padding(horizontal = Space.m, vertical = Space.s),
            ) {
                Surface(Modifier.fillMaxWidth().onGloballyPositioned(controls.reserve("home_header"))
                    .onSizeChanged { searchHeight = with(density) { it.height.toDp() } + Space.s * 2 },
                    color = LocalAppColors.current.surface, shape = Shapes.dialog, shadowElevation = 5.dp) {
                    Box(Modifier.padding(horizontal = Space.s)) {
                        HomeHeader(actions) {
                            actions.onDetent(PanelDetent.HALF)
                            discovering = true
                        }
                    }
                }
                ui.ongoing?.let {
                    OngoingRow(it, actions.onResumeNavigation,
                        Modifier.onGloballyPositioned(controls.reserve("ongoing_trip")))
                }
                if (ui.ongoing == null && height >= 480.dp && !isLow) {
                    val works = remember(d.areaIds, d.pointsById, subjects) {
                        areaWorks(d.areaIds, d.pointsById, subjects)
                    }
                    if (works.isNotEmpty()) MapWorks(works, ui.imagesEnabled, actions.onSubject,
                        Modifier.onGloballyPositioned(controls.reserve("area_works")))
                }
            }
            ToastHost(message, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = top), inset = Space.s)
        } else {
            val tabHeight = if (tabs) bottom else 0.dp
            SheetScaffold(
                detent = d.panel.presentation.detent,
                onDetentChange = {
                    if (overview && it == PanelDetent.COLLAPSED) discovering = false else actions.onDetent(it)
                },
                modifier = Modifier.padding(bottom = tabHeight),
                mediumRatio = SheetRatios.of(panel.layerKind()),
                wide = wide,
                layerKey = panel.key,
                layerDepth = d.panel.stack.size,
                background = { insets ->
                    // The card stops above the tabs. Keep the map at the full window height
                    // even when opening search hides the tabs as the keyboard comes up.
                    Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).height(height)) {
                        map(insets.aboveTabs(tabHeight))
                    }
                },
                header = slots.header,
                body = slots.body,
                footer = slots.footer,
                // A fixed footer and a wrapped heading must leave room for the first place and its action.
                leastBody = if (isLargeText() && (panel == DiscoveryPanel.Trip || panel is DiscoveryPanel.Point)) {
                    val line = with(density) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
                    // When the two actions wrap, leave the second one above the fixed footer too.
                    val rows = if (panel is DiscoveryPanel.Point) 5 else 3
                    maxOf(slots.leastBody, line * rows + Space.l)
                } else slots.leastBody,
                overlay = { insets -> HomeOverlay(ui, actions, insets, wide, height - tabHeight, bearing, controls) },
                message = { insets ->
                    val free = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(start = insets.start, end = insets.end)
                    ToastHost(message, free, inset = Space.s)
                },
            )
        }
        if (tabs) MainTabs(book,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .onSizeChanged { bottom = with(density) { it.height.toDp() } }
                .onGloballyPositioned(controls.reserve("main_tabs")))
    }
}

/** Tells the trace when the screen is there and when it is first drawn. */
@Composable
private fun Modifier.tracingTheStart(): Modifier {
    val trace = LocalDiscoveryTrace.current
    val isDrawn = remember { AtomicBoolean(false) }
    DisposableEffect(Unit) {
        trace.mark(DiscoveryLoadPhase.DISCOVERY_ENTER)
        onDispose { }
    }
    return drawWithContent {
        drawContent()
        // Application shell draw commands only; native basemap rendering is a separate event.
        if (isDrawn.compareAndSet(false, true)) trace.mark(DiscoveryLoadPhase.SHELL_DRAWN)
    }
}

/**
 * What the screen says right now: what a card had to tell ([toast]) before what the models have.
 * Each stays as long as it takes to read, and the next one follows.
 */
@Composable
private fun shownMessage(ui: HomeUi, actions: HomeActions, toast: MutableState<String?>): String? {
    val message = toast.value ?: ui.discovery.message ?: ui.selection.errorMessage
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        delay(toastMillis(message))
        when {
            toast.value != null -> toast.value = null
            ui.discovery.message != null -> actions.onMessageShown()
            else -> actions.onSelectionMessageShown()
        }
    }
    return message
}

/** A finger moves the map, and a card that covers it makes way. */
private fun HomeActions.mapDragged(panel: DiscoveryPanelState, wide: Boolean) {
    onManualMove()
    if (makesWayForDrag(panel, wide)) onDetent(PanelDetent.COLLAPSED)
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
    leastBody = slots.leastBody,
)
