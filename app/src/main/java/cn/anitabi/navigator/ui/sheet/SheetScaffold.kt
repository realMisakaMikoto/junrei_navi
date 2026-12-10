package cn.anitabi.navigator.ui.sheet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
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
 * Full-screen background (the map) with one persistent card on top.
 *
 * Phones get a bottom card with three stages; wide windows get a fixed side panel.
 * The card height only changes through [detent]; [onDetentChange] reports user drags.
 * Map padding is published through [SheetInsets.settledBottom], which changes only
 * after the card stops moving.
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
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    overlay: @Composable BoxScope.(SheetInsets) -> Unit = {},
) {
    val density = LocalDensity.current
    val colors = LocalAppColors.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val containerPx = with(density) { maxHeight.toPx() }
        if (wide) {
            val insets = SheetInsets(0.dp, 0.dp, Size.sideSheetWidth, expanded = false, settledKey = layerKey)
            Box(Modifier.fillMaxSize()) { background(insets) }
            Surface(color = colors.surface, shadowElevation = 2.dp, modifier = Modifier.width(Size.sideSheetWidth).fillMaxHeight().testTag(TestTags.SHEET)) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = Space.l)) {
                    Box(Modifier.height(Space.s))
                    header()
                    Column(Modifier.fillMaxWidth().weight(1f)) { body() }
                    if (footer != null) SheetFooter(footer)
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
        val height = remember { Animatable(0f) }
        var settled by remember { mutableFloatStateOf(0f) }
        var settledKey by remember { mutableStateOf<Any?>(null) }
        var dragging by remember { mutableStateOf(false) }
        val currentDetent by rememberUpdatedState(detent)
        val currentHeights by rememberUpdatedState(heights)
        val scope = rememberCoroutineScope()

        LaunchedEffect(detent, heights, layerKey) {
            if (dragging) return@LaunchedEffect
            val target = heights.of(detent)
            if (height.value == 0f) height.snapTo(target) else height.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 500f))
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
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(liveDp)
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
                                height.animateTo(currentHeights.of(target), spring(dampingRatio = 0.9f, stiffness = 500f))
                                settled = currentHeights.of(target)
                                if (target != currentDetent) onDetentChange(target)
                            },
                        )
                        .padding(horizontal = Space.l),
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
                    Column(Modifier.onSizeChanged { headerPx = it.height.toFloat() }) { header() }
                    Box(Modifier.height(Space.s))
                }
                if (showBody) {
                    // The keyboard covers the bottom of the card: the list and footer make room for it,
                    // the handle and header never do, so a keyboard taller than the card can not hide them.
                    Column(Modifier.fillMaxWidth().weight(1f).imePadding()) {
                        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = Space.l)) { body() }
                        if (footer != null) SheetFooter(footer, Modifier.padding(horizontal = Space.l).navigationBarsPadding())
                        else Box(Modifier.navigationBarsPadding())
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
        HorizontalDivider(color = colors.hairline)
        Column(modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.l), content = content)
    }
}
