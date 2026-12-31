package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SheetCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.SecondTaps
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.noticingTaps
import cn.anitabi.navigator.ui.design.paperShadow
import cn.anitabi.navigator.ui.design.takingNoSecondTap
import cn.anitabi.navigator.ui.discovery.PanelDetent

/**
 * What the map and floating controls need to know about the card, and about the system bars and
 * the display cutout around it. In landscape those take room at the sides, on some phones both.
 */
data class SheetInsets(
    /** Live card height, follows the finger and animation; use for floating controls. */
    val liveBottom: Dp,
    /** Card height once it has settled; use for map padding only. */
    val settledBottom: Dp,
    /** Width covered on the start side: by the side panel with the bar it stands on, or by a bar alone. */
    val start: Dp,
    val expanded: Boolean,
    /** Layer whose height [settledBottom] belongs to; camera moves wait for the current one. */
    val settledKey: Any? = null,
    /** Width a system bar or a cutout covers on the end side. */
    val end: Dp = 0.dp,
) {
    val mapPadding: PaddingValues get() = PaddingValues(start = start, end = end, bottom = settledBottom)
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

/** The map keeps its last settled padding while the card moves. Defer renderer changes too. */
internal val LocalSheetMoving = compositionLocalOf { false }

private val SHEET_SHADOW = 24.dp

/** How far the card keeps what it holds from its own edge. */
private val SHEET_GUTTER = Space.xl

/** The line between the list and what is pinned below it. */
private val FOOTER_LINE = 1.dp

/** How much of its list a half-open card shows at least, between its header and its footer: one row. */
internal val LIST_PEEK = Size.rowMin

/** What the bottom card and the side panel both draw: the card's parts, the map behind it and what lies over the two. */
private class SheetParts(
    val layerKey: Any,
    val layer: SheetLayer,
    val memory: LayerMemory,
    val headerHeights: HeaderHeights,
    val taps: SecondTaps,
    val background: @Composable BoxScope.(SheetInsets) -> Unit,
    val overlay: @Composable BoxScope.(SheetInsets) -> Unit,
    val message: @Composable BoxScope.(SheetInsets) -> Unit,
)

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
 *
 * A half-open card shows at least [leastBody] of its [body], also where [mediumRatio] gives it less.
 *
 * What stands in [overlay] floats on the map, and the card may cover it. A [message] lies on top
 * of the card, because a fully open one leaves less room above it than a line of text takes.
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
    leastBody: Dp = LIST_PEEK,
    overlay: @Composable BoxScope.(SheetInsets) -> Unit = {},
    message: @Composable BoxScope.(SheetInsets) -> Unit = {},
) {
    val layer = SheetLayer(header, body, footer, leastBody)
    val memory = rememberLayerMemory()
    memory.show(layerKey, layerDepth, layer)
    val headerHeights = remember { HeaderHeights() }
    headerHeights.show(layerKey)
    val taps = remember { SecondTaps() }
    val parts = SheetParts(layerKey, layer, memory, headerHeights, taps, background, overlay, message)
    KeepingTheBackground {
        BoxWithConstraints(modifier.fillMaxSize().noticingTaps(taps, layerKey)) {
            if (wide) SidePanel(parts) else BottomCard(parts, detent, onDetentChange, mediumRatio)
        }
    }
}

/**
 * The room system bars and a display cutout take. The keyboard is not in it: what floats over the
 * map stays where it is while somebody types.
 */
@Composable
private fun barsAndCutout(): PaddingValues = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()

/** The card beside the map: as tall as the window, without stages and without a handle. */
@Composable
private fun BoxScope.SidePanel(parts: SheetParts) {
    val colors = LocalAppColors.current
    val direction = LocalLayoutDirection.current
    val bars = barsAndCutout()
    // The panel stands on whatever is at its edge, so it is wider by that much and keeps its room.
    val width = Size.sideSheetWidth + bars.calculateStartPadding(direction)
    val bottom = bars.calculateBottomPadding()
    val insets = SheetInsets(
        bottom, bottom, start = width, expanded = false, settledKey = parts.layerKey, end = bars.calculateEndPadding(direction),
    )
    val ownSides = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
    Box(Modifier.fillMaxSize()) { parts.background(this, insets) }
    Surface(
        color = colors.surface,
        border = BorderStroke(1.dp, colors.hairline),
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .paperShadow(Shapes.row, SHEET_SHADOW)
            .testTag(TestTags.SHEET)
            .takingNoSecondTap(parts.taps),
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(ownSides).padding(horizontal = SHEET_GUTTER)) {
            Box(Modifier.height(Space.s))
            Column(Modifier.onSizeChanged { parts.headerHeights.measured(it.height.toFloat()) }) {
                LayerSwitch(parts.layerKey, parts.memory, parts.layer) { shown, _ -> Column { shown.header(this) } }
            }
            LayerSwitch(parts.layerKey, parts.memory, parts.layer, Modifier.fillMaxWidth().weight(1f)) { shown, leaving ->
                Column(Modifier.fillMaxSize().stayingUnder(parts.headerHeights, leaving)) {
                    Column(Modifier.fillMaxWidth().weight(1f)) { shown.body(this) }
                    shown.footer?.let { SheetFooter(it) }
                }
            }
        }
    }
    // What floats beside the panel has nothing left to keep clear of on the panel's side.
    val beside = Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
    Box(beside) {
        parts.overlay(this, insets)
        parts.message(this, insets)
    }
}

/** The card at the bottom of the map, as tall as its stage, a finger or the way between two stages says. */
@Composable
private fun BoxWithConstraintsScope.BottomCard(
    parts: SheetParts,
    detent: PanelDetent,
    onDetentChange: (PanelDetent) -> Unit,
    mediumRatio: Float,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val colors = LocalAppColors.current
    val bars = barsAndCutout()
    val isOpen = detent != PanelDetent.COLLAPSED
    // Null for the one frame in which the parts of a new layer are measured for the first time.
    var headerPx by remember(parts.layerKey) { mutableStateOf<Float?>(null) }
    var footerPx by remember(parts.layerKey) { mutableStateOf<Float?>(null) }
    val isMeasured = headerPx != null && (footerPx != null || parts.layer.footer == null || !isOpen)
    val heights = sheetHeights(parts.layer, headerPx ?: 0f, footerPx ?: 0f, mediumRatio)
    val card = rememberCardHeight(detent, heights.takeIf { isMeasured }, parts.layerKey)
    val insets = SheetInsets(
        liveBottom = with(density) { card.px.toDp() },
        settledBottom = with(density) { card.rest.height.toDp() },
        start = bars.calculateStartPadding(direction),
        expanded = detent == PanelDetent.EXPANDED,
        settledKey = card.rest.layerKey,
        end = bars.calculateEndPadding(direction),
    )
    val release = { growing: Float ->
        val stage = SheetStages.settle(card.heldFrom, card.px, growing, heights, density.density)
        card.letGo(heights.of(stage), parts.layerKey)
        if (stage != detent) onDetentChange(stage)
    }
    val moving = card.isHeld || insets.settledKey != parts.layerKey || insets.liveBottom != insets.settledBottom
    CompositionLocalProvider(LocalSheetMoving provides moving) {
        Box(Modifier.fillMaxSize()) { parts.background(this, insets) }
    }
    Box(Modifier.fillMaxSize()) { parts.overlay(this, insets) }
    Surface(
        color = colors.surface,
        shape = Shapes.sheet,
        border = BorderStroke(1.dp, colors.hairline),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(insets.liveBottom)
            .paperShadow(Shapes.sheet, SHEET_SHADOW)
            .testTag(TestTags.SHEET)
            .takingNoSecondTap(parts.taps),
    ) {
        val ownSides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
        Column(Modifier.fillMaxSize().cardGestures(card, heights, release).windowInsetsPadding(ownSides)) {
            CardHeader(parts, detent, heights, onDetentChange) { headerPx = it }
            // The smallest card has no room for the list and the footer. They stay as long as a finger holds
            // the card, which may well be on the list, and come before it opens, so that they are measured.
            if (isOpen || card.isHeld || card.px > heights.compact + 1f) CardBody(parts, Modifier.weight(1f)) { footerPx = it }
        }
    }
    Box(Modifier.fillMaxSize()) { parts.message(this, insets) }
}

/**
 * The three heights for a [layer] whose header is [headerPx] high, which has to fit even when nothing
 * else does, and whose footer takes [footerPx]: it holds the card's main action and has to fit once
 * the card is half open.
 */
@Composable
private fun BoxWithConstraintsScope.sheetHeights(layer: SheetLayer, headerPx: Float, footerPx: Float, mediumRatio: Float): SheetHeights {
    val density = LocalDensity.current
    val navigationBarPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val handlePx = with(density) { (Size.handleHeight + Space.s * 2 + Space.s).toPx() }
    val compactContent = handlePx + navigationBarPx + headerPx
    val topGap = with(density) { SheetStages.EXPANDED_TOP_GAP_DP.dp.toPx() }
    val statusBarPx = WindowInsets.statusBars.getTop(density).toFloat()
    val belowHeader = with(density) { layer.leastBody.toPx() } + if (layer.footer == null) 0f else footerPx
    return SheetStages.heights(
        container = with(density) { maxHeight.toPx() },
        compactContent = compactContent,
        mediumContent = compactContent + belowHeader,
        mediumRatio = mediumRatio,
        topGap = topGap,
        // The card may come close to the clock, and never under it.
        leastGap = maxOf(statusBarPx, with(density) { SheetStages.LEAST_TOP_GAP_DP.dp.toPx() }).coerceAtMost(topGap),
    )
}

/**
 * The height of the bottom card, which follows [detent], the layer and the window whenever no finger holds it.
 * While its [heights] are not known it stays as it is: a guess would be taken for its place by the map behind it.
 */
@Composable
internal fun rememberCardHeight(detent: PanelDetent, heights: SheetHeights?, layerKey: Any): CardHeight {
    val motion = LocalSheetMotion.current
    val scope = rememberCoroutineScope()
    // A card that follows another screen's card starts at that card's height and grows from there.
    val card = remember { CardHeight(motion?.lastHeightPx ?: 0f, scope) }
    LaunchedEffect(card, motion) {
        if (motion != null) snapshotFlow { card.px }.collect { motion.lastHeightPx = it }
    }
    LaunchedEffect(detent, heights, layerKey) {
        if (heights != null && !card.isHeld) card.moveTo(heights.of(detent), layerKey)
    }
    // Whoever takes hold of the card is done typing, and the keyboard would cover what the card holds.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(card.isHeld) { if (card.isHeld) keyboard?.hide() }
    return card
}

/**
 * The part that shows at every stage. [onHeight] is told how tall the header wants to be, also while
 * the card is too low for it: the card is made as tall as that, so it must not be cut to the card.
 */
@Composable
private fun CardHeader(
    parts: SheetParts,
    detent: PanelDetent,
    heights: SheetHeights,
    onDetentChange: (PanelDetent) -> Unit,
    onHeight: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER)) {
        SheetHandle(detent, heights, onDetentChange)
        val asTallAsItWants = Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
        Column(asTallAsItWants.onSizeChanged { parts.headerHeights.measured(it.height.toFloat()) }) {
            LayerSwitch(parts.layerKey, parts.memory, parts.layer) { shown, leaving ->
                // Not measured around the switch: for one frame that is still as tall as the layer before.
                Column(Modifier.onSizeChanged { if (!leaving) onHeight(it.height.toFloat()) }) { shown.header(this) }
            }
        }
        Box(Modifier.height(Space.s))
    }
}

/**
 * The list and the pinned footer. The keyboard covers the bottom of the card: these two make room
 * for it, the handle and header never do, so a keyboard taller than the card can not hide them.
 * [onFooterHeight] is told how tall the footer wants to be, also while the card is too low for it.
 */
@Composable
private fun CardBody(parts: SheetParts, modifier: Modifier, onFooterHeight: (Float) -> Unit) {
    LayerSwitch(parts.layerKey, parts.memory, parts.layer, modifier.fillMaxWidth().imePadding().clipToBounds()) { shown, leaving ->
        Column(Modifier.fillMaxSize().stayingUnder(parts.headerHeights, leaving).navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = SHEET_GUTTER)) { shown.body(this) }
            shown.footer?.let { footer ->
                val asTallAsItWants = Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
                Box(asTallAsItWants.onSizeChanged { if (!leaving) onFooterHeight(it.height.toFloat()) }) {
                    SheetFooter(footer, Modifier.padding(horizontal = SHEET_GUTTER))
                }
            }
        }
    }
}

/**
 * Tapping the handle steps the card. TalkBack says what it is and how far the card is open, and
 * gets explicit expand and collapse actions.
 */
@Composable
private fun ColumnScope.SheetHandle(detent: PanelDetent, heights: SheetHeights, onDetentChange: (PanelDetent) -> Unit) {
    val tapped = SheetStages.tapped(detent, heights)
    val up = SheetStages.step(detent, 1)
    val down = SheetStages.step(detent, -1)
    val keyboard = LocalSoftwareKeyboardController.current
    // A tap moves the card as a finger does, so it ends the typing as well.
    val moveTo = { stage: PanelDetent ->
        keyboard?.hide()
        onDetentChange(stage)
    }
    Box(
        Modifier
            .align(Alignment.CenterHorizontally)
            .clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = if (tapped < detent) CommonCopy.COLLAPSE else CommonCopy.EXPAND,
                role = Role.Button,
            ) { moveTo(tapped) }
            .semantics {
                contentDescription = SheetCopy.CARD
                stateDescription = when (detent) {
                    PanelDetent.COLLAPSED -> CommonCopy.FOLDED
                    PanelDetent.HALF -> SheetCopy.HALF_OPEN
                    PanelDetent.EXPANDED -> CommonCopy.UNFOLDED
                }
                customActions = listOfNotNull(
                    CustomAccessibilityAction(CommonCopy.EXPAND) { moveTo(up); true }.takeIf { up != detent },
                    CustomAccessibilityAction(CommonCopy.COLLAPSE) { moveTo(down); true }.takeIf { down != detent },
                )
            }
            .padding(horizontal = Space.l, vertical = Space.s)
            .testTag(TestTags.SHEET_HANDLE),
    ) {
        Box(Modifier.size(Size.handleWidth, Size.handleHeight).background(LocalAppColors.current.surfaceStrong, Shapes.pill))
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
        Box(Modifier.fillMaxWidth().height(FOOTER_LINE).background(colors.hairline))
        Column(modifier.fillMaxWidth().padding(top = Space.m, bottom = Space.l), content = content)
    }
}

/**
 * The same line from edge to edge of the card, above a row that is pinned below the list and stands
 * between the gutters. Without it the row reads as the last one of the list.
 */
internal fun Modifier.footerLine(color: Color): Modifier = drawBehind {
    val gutter = SHEET_GUTTER.toPx()
    if (size.height > 0f) drawRect(color, Offset(-gutter, 0f), size.copy(width = size.width + 2 * gutter, height = FOOTER_LINE.toPx()))
}
