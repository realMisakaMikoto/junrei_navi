package cn.anitabi.navigator.ui.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.paperShadow
import cn.anitabi.navigator.ui.discovery.PanelDetent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.ui.copy.CommonCopy
import kotlinx.coroutines.launch

/** What the map and floating controls need to know about the card. */
data class SheetInsets(
    /** Live card height, follows the finger and animation; use for floating controls. */
    val liveBottom: Dp,
    /** Card height once it has settled; use for map padding only. */
    val settledBottom: Dp,
    /** Width covered on the start side when the card is a side panel. */
    val start: Dp,
    val expanded: Boolean,
    /** Layer whose height [settledBottom] belongs to; camera moves wait for the current one. */
    val settledKey: Any? = null,
) {
    val mapPadding: PaddingValues get() = PaddingValues(start = start, bottom = settledBottom)
}

/**
 * Carries the card's height from one screen to the next. Every screen draws its own card, and
 * the next one starts at the height the last one had, so it reads as one card changing shape
 * instead of one card replacing another.
 */
class SheetMotion {
    var lastHeightPx: Float = 0f
}

/** Null where nothing spans the screens, as in a test of one screen; the card then starts at its own height. */
val LocalSheetMotion = staticCompositionLocalOf<SheetMotion?> { null }

private val SHEET_SHADOW = 24.dp

/** How far the card keeps what it holds from its own edge. */
private val SHEET_GUTTER = Space.xl

/** The three parts of the card for one layer. */
private class SheetLayer(
    val header: @Composable ColumnScope.() -> Unit,
    val body: @Composable ColumnScope.() -> Unit,
    val footer: (@Composable ColumnScope.() -> Unit)?,
)

/**
 * Keeps the layer that was showing before the current one, as it last looked, so it can be drawn
 * while it leaves. Written while composing: the newest layer always wins, and the one before it
 * is only ever read for the moment of the change.
 *
 * This only works for parts built outside composition, as every layer function here builds them:
 * each call then makes new lambdas that hold what they were given. A lambda written inline in a
 * composable is one object that Compose updates in place, so the "old" one would show the new
 * layer too, and anything keyed by the layer would be composed twice. Such a layer is not drawn
 * while it leaves; see [layerFor].
 */
private class LayerMemory {
    private var key: Any? = null
    private var depth = 0
    private var layer: SheetLayer? = null
    private var leavingKey: Any? = null
    private var leaving: SheetLayer? = null

    /** Whether the last change went deeper into the card or came back out of it. */
    var forward = true
        private set

    fun show(key: Any, depth: Int, layer: SheetLayer) {
        if (this.key != key) {
            leavingKey = this.key
            leaving = this.layer
            forward = depth >= this.depth
            this.key = key
            this.depth = depth
        }
        this.layer = layer
    }

    /** The parts to draw for [key]: the [current] ones, the ones that are leaving, or nothing. */
    fun layerFor(key: Any, current: SheetLayer): SheetLayer? {
        if (key == this.key) return current
        val old = leaving?.takeIf { key == leavingKey } ?: return null
        val isItsOwn = old.header !== current.header && old.body !== current.body
        return old.takeIf { isItsOwn }
    }
}

/**
 * Full-screen background (the map) with one persistent card on top.
 *
 * Phones get a bottom card with three stages; wide windows get a fixed side panel.
 * The card height only changes through [detent]; [onDetentChange] reports user drags.
 * Map padding is published through [SheetInsets.settledBottom], which changes only
 * after the card stops moving.
 *
 * When [layerKey] changes the old layer fades out as the new one fades in a few steps away:
 * from below when [layerDepth] grew, from above when the card came back out of a layer.
 */
@Composable
fun SheetScaffold(
    detent: PanelDetent,
    onDetentChange: (PanelDetent) -> Unit,
    mediumRatio: Float,
    wide: Boolean,
    background: @Composable BoxScope.(SheetInsets) -> Unit,
    header: @Composable ColumnScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    layerKey: Any = Unit,
    layerDepth: Int = 0,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    overlay: @Composable BoxScope.(SheetInsets) -> Unit = {},
) {
    val density = LocalDensity.current
    val colors = LocalAppColors.current
    val motion = LocalSheetMotion.current
    val layer = SheetLayer(header, body, footer)
    val memory = remember { LayerMemory() }
    memory.show(layerKey, layerDepth, layer)
    val headerHeights = remember { HeaderHeights() }
    headerHeights.show(layerKey)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val containerPx = with(density) { maxHeight.toPx() }
        if (wide) {
            val insets = SheetInsets(0.dp, 0.dp, Size.sideSheetWidth, expanded = false, settledKey = layerKey)
            Box(Modifier.fillMaxSize()) { background(insets) }
            Surface(
                color = colors.surface,
                border = BorderStroke(1.dp, colors.hairline),
                modifier = Modifier.width(Size.sideSheetWidth).fillMaxHeight().paperShadow(Shapes.row, SHEET_SHADOW).testTag(TestTags.SHEET),
            ) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = SHEET_GUTTER)) {
                    Box(Modifier.height(Space.s))
                    Column(Modifier.onSizeChanged { headerHeights.measured(it.height.toFloat()) }) {
                        LayerSwitch(layerKey, memory, layer) { shown, _ -> Column { shown.header(this) } }
                    }
                    LayerSwitch(layerKey, memory, layer, Modifier.fillMaxWidth().weight(1f)) { shown, leaving ->
                        Column(Modifier.fillMaxSize().stayingUnder(headerHeights, leaving)) {
                            Column(Modifier.fillMaxWidth().weight(1f)) { shown.body(this) }
                            shown.footer?.let { SheetFooter(it) }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize()) { overlay(insets) }
            return@BoxWithConstraints
        }

        var headerPx by remember(layerKey) { mutableFloatStateOf(0f) }
        val navigationBarPx = WindowInsets.navigationBars.getBottom(density).toFloat()
        val handlePx = with(density) { (Size.handleHeight + Space.s * 2 + Space.s).toPx() } + navigationBarPx
        val heights = SheetStages.heights(
            container = containerPx,
            compactContent = handlePx + headerPx,
            mediumRatio = mediumRatio,
            topGap = with(density) { SheetStages.EXPANDED_TOP_GAP_DP.dp.toPx() },
        )
        // A card that follows another screen's card starts at that card's height and grows from there.
        val height = remember { Animatable(motion?.lastHeightPx ?: 0f) }
        LaunchedEffect(height, motion) {
            if (motion != null) snapshotFlow { height.value }.collect { motion.lastHeightPx = it }
        }
        var settled by remember { mutableFloatStateOf(0f) }
        var settledKey by remember { mutableStateOf<Any?>(null) }
        var dragging by remember { mutableStateOf(false) }
        val currentDetent by rememberUpdatedState(detent)
        val currentHeights by rememberUpdatedState(heights)
        val scope = rememberCoroutineScope()

        LaunchedEffect(detent, heights, layerKey) {
            if (dragging) return@LaunchedEffect
            val target = heights.of(detent)
            if (height.value == 0f) height.snapTo(target) else height.animateTo(target, Motion.spatial())
            settled = target
            settledKey = layerKey
        }

        val dragState = rememberDraggableState { delta ->
            scope.launch { height.snapTo(currentHeights.clamp(height.value - delta)) }
        }
        val liveDp = with(density) { height.value.toDp() }
        val insets = SheetInsets(
            liveBottom = liveDp,
            settledBottom = with(density) { settled.toDp() },
            start = 0.dp,
            expanded = detent == PanelDetent.EXPANDED,
            settledKey = settledKey,
        )
        // Below the compact stage only the handle and header fit; the list and footer would be squeezed.
        val showBody = height.value > heights.compact + 1f

        Box(Modifier.fillMaxSize()) { background(insets) }
        Box(Modifier.fillMaxSize()) { overlay(insets) }
        Surface(
            color = colors.surface,
            shape = Shapes.sheet,
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(liveDp)
                .paperShadow(Shapes.sheet, SHEET_SHADOW)
                .testTag(TestTags.SHEET),
        ) {
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Vertical,
                            onDragStarted = { dragging = true },
                            onDragStopped = { velocity ->
                                // Drag deltas are positive downward; the card grows when dragged up.
                                val target = SheetStages.settle(currentDetent, height.value, -velocity, currentHeights)
                                dragging = false
                                height.animateTo(currentHeights.of(target), Motion.spatial())
                                settled = currentHeights.of(target)
                                if (target != currentDetent) onDetentChange(target)
                            },
                        )
                        .padding(horizontal = SHEET_GUTTER),
                ) {
                    // Tapping the handle steps the card; TalkBack gets explicit expand and collapse actions.
                    val up = SheetStages.step(detent, 1)
                    val down = SheetStages.step(detent, -1)
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .clickable(
                                interactionSource = null,
                                indication = null,
                                onClickLabel = if (detent == PanelDetent.EXPANDED) CommonCopy.COLLAPSE else CommonCopy.EXPAND,
                            ) { onDetentChange(if (detent == PanelDetent.EXPANDED) PanelDetent.HALF else up) }
                            .semantics {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(CommonCopy.EXPAND) { onDetentChange(up); true }.takeIf { up != detent },
                                    CustomAccessibilityAction(CommonCopy.COLLAPSE) { onDetentChange(down); true }.takeIf { down != detent },
                                )
                            }
                            .padding(horizontal = Space.l, vertical = Space.s)
                            .testTag(TestTags.SHEET_HANDLE),
                    ) {
                        Box(Modifier.size(Size.handleWidth, Size.handleHeight).background(colors.surfaceStrong, Shapes.pill))
                    }
                    Column(
                        Modifier.onSizeChanged {
                            headerPx = it.height.toFloat()
                            headerHeights.measured(headerPx)
                        },
                    ) {
                        LayerSwitch(layerKey, memory, layer) { shown, _ -> Column { shown.header(this) } }
                    }
                    Box(Modifier.height(Space.s))
                }
                if (showBody) {
                    // The keyboard covers the bottom of the card: the list and footer make room for it,
                    // the handle and header never do, so a keyboard taller than the card can not hide them.
                    LayerSwitch(layerKey, memory, layer, Modifier.fillMaxWidth().weight(1f).imePadding().clipToBounds()) { shown, leaving ->
                        Column(Modifier.fillMaxSize().stayingUnder(headerHeights, leaving)) {
                            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = SHEET_GUTTER)) { shown.body(this) }
                            val shownFooter = shown.footer
                            if (shownFooter != null) SheetFooter(shownFooter, Modifier.padding(horizontal = SHEET_GUTTER).navigationBarsPadding())
                            else Box(Modifier.navigationBarsPadding())
                        }
                    }
                }
            }
        }
    }
}

/**
 * Pinned card footer for the card's main action. It sits below the scrolling
 * list, never inside it, so list rows can not slide underneath the action.
 */
@Composable
private fun SheetFooter(content: @Composable ColumnScope.() -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
        Column(modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.l), content = content)
    }
}

/**
 * How tall the header is, and how tall the header of the layer before this one was. Headers
 * differ from layer to layer, and the new one takes its room at once; with these two heights the
 * body that is leaving can stay where it was instead of jumping by the difference while it fades.
 * Written while composing, as [LayerMemory] is.
 */
private class HeaderHeights {
    private var key: Any? = null
    private var now by mutableFloatStateOf(0f)
    private var before by mutableFloatStateOf(0f)

    /** A new layer is showing: what was measured so far belongs to the one that leaves. */
    fun show(key: Any) {
        if (this.key == key) return
        this.key = key
        before = now
    }

    fun measured(px: Float) {
        now = px
    }

    /** How far a body laid out under the new header moves to sit where it sat under the old one. */
    val leavingShift: Float get() = if (before > 0f && now > 0f) before - now else 0f
}

private fun Modifier.stayingUnder(heights: HeaderHeights, leaving: Boolean): Modifier =
    if (leaving) graphicsLayer { translationY = heights.leavingShift } else this

/**
 * Draws one part of the card and, while [layerKey] changes, the same part of the layer that is
 * leaving; [part] is told which of the two it draws. The part takes the new layer's size at
 * once, so the card's height is never measured from something half way between two layers.
 */
@Composable
private fun LayerSwitch(
    layerKey: Any,
    memory: LayerMemory,
    current: SheetLayer,
    modifier: Modifier = Modifier,
    part: @Composable (SheetLayer, leaving: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    // Read as state inside, so the layer on screen is always the newest one, also in the middle
    // of a change, when the animation still holds the content it was given at its start.
    val latest by rememberUpdatedState(current)
    val latestKey by rememberUpdatedState(layerKey)
    AnimatedContent(
        targetState = layerKey,
        modifier = modifier,
        transitionSpec = {
            Motion.layerChange(density, memory.forward) using SizeTransform(clip = false) { _, _ -> snap() }
        },
        label = "sheet layer",
    ) { key ->
        memory.layerFor(key, latest)?.let { part(it, key != latestKey) }
    }
}
