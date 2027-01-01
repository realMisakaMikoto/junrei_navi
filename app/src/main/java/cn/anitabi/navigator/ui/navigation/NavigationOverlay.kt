package cn.anitabi.navigator.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.MapTool
import cn.anitabi.navigator.ui.design.mapToolSize
import cn.anitabi.navigator.ui.design.MapPill
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rememberLast
import cn.anitabi.navigator.ui.map.FRAME_MARGIN
import cn.anitabi.navigator.ui.sheet.SheetInsets
import kotlinx.coroutines.delay

/** The two choices about guidance that are kept from trip to trip. */
class GuidanceSettings(
    val isVoiceOn: Boolean = true,
    val isHeadingUp: Boolean = true,
    val onVoiceChange: (Boolean) -> Unit = {},
    val onHeadingUpChange: (Boolean) -> Unit = {},
)

/** Kept clear around floating things inside the part that moves, so their shadow moves with them. */
private val FLOAT_INSET = Space.m

/** The map's own credit stands at the start of the edge above the card. */
private val PILL_START = 44.dp

/** Half a marker and a little air: what a place needs to be seen beside something that floats. */
private val MARKER_ROOM = 20.dp

/**
 * What an overview of the way keeps clear. The buttons take the end side, and where the user
 * [canComeBack] from it, the pill that does it lies along the edge above the card.
 */
internal fun overviewMargins(canComeBack: Boolean, controls: DpSize): PaddingValues {
    val bottom = maxOf(controls.height, if (canComeBack) Size.touch else 0.dp)
    return PaddingValues(
        start = FRAME_MARGIN,
        top = FRAME_MARGIN,
        end = FLOAT_INSET + controls.width + MARKER_ROOM,
        bottom = if (bottom > 0.dp) FLOAT_INSET + bottom + MARKER_ROOM else FRAME_MARGIN,
    )
}

private val BANNER_MAX_WIDTH = 440.dp

/**
 * Everything that floats on the map: what to do next at the top, the ways to look at the map at
 * the end side, and the way back to the user next to the card. None of them lies on another, not
 * even in a low window or with large text, as long as the turn leaves the height of one button. With
 * less they cover its end rather than the card. All of them leave while a fully open card covers the
 * map. [onBannerHeight] tells how much of the map's top the banner covers.
 */
@Composable
internal fun BoxScope.NavigationOverlay(
    plan: TourPlan,
    state: NavigationRuntimeState,
    kind: NavigationKind,
    map: GuidanceMapState,
    settings: GuidanceSettings,
    insets: SheetInsets,
    wide: Boolean,
    onBannerHeight: (Dp) -> Unit,
) {
    val isAfloat = wide || !insets.expanded
    val now = rememberNow()
    val banner = navigationBanner(plan, state, rememberNewProblem(state.errorMessage), now)
    // The tallest one so far, so that in a low window the buttons do not change places at every turn.
    var tallestBanner by remember { mutableStateOf(0.dp) }
    FloatingBanner(banner, isAfloat, insets, Modifier.align(if (wide) Alignment.TopStart else Alignment.TopCenter)) { height ->
        tallestBanner = maxOf(tallestBanner, height)
        onBannerHeight(height)
    }
    if (kind == NavigationKind.RECOVER) return

    // They ride on the card, but are laid out for where it last stood below them. On its way through a
    // low window they would otherwise change places.
    val rest = rememberLast(insets.settledBottom.takeIf { isAfloat && it == insets.liveBottom }) ?: insets.liveBottom
    val aboveCard = rest + (if (wide) Space.l else Space.m) - FLOAT_INSET
    Row(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .below(tallestBanner)
            .padding(start = insets.start, end = insets.end, bottom = aboveCard)
            .offset { IntOffset(x = 0, y = (rest - insets.liveBottom).roundToPx()) },
        verticalAlignment = Alignment.Bottom,
    ) {
        // The buttons are measured first, and the pill takes the width they leave. With less height than
        // it needs it covers what lies above it, as they do.
        Box(Modifier.weight(1f).wrapContentHeight(Alignment.Bottom, unbounded = true)) {
            RecenterPill(isAfloat && map.isAway && state.currentLocation != null, map)
        }
        GuidanceControls(
            isAfloat,
            map,
            settings,
            canTurn = canTurnMap(plan, state, kind, now),
            hasVoice = state.isRunning,
        )
    }
}

/** Keeps clear of a [banner] of this height, which has the status bar in it, or of that bar alone. */
private fun Modifier.below(banner: Dp): Modifier =
    if (banner > FLOAT_INSET) padding(top = banner - FLOAT_INSET) else statusBarsPadding()

/**
 * What to do next. It is away while the card covers the map and [nothing floats on that][isAfloat].
 * [onHeight] is told nothing in that time, not even that there is no banner any more, because the
 * map would move for it behind the card.
 */
@Composable
private fun FloatingBanner(
    banner: NavigationBanner?,
    isAfloat: Boolean,
    insets: SheetInsets,
    modifier: Modifier,
    onHeight: (Dp) -> Unit,
) {
    val density = LocalDensity.current
    val isShown = isAfloat && banner != null
    LaunchedEffect(isAfloat, banner == null) { if (isAfloat && banner == null) onHeight(0.dp) }
    // It leaves still saying what it said last.
    val shown = rememberLast(banner)
    AnimatedVisibility(isShown, modifier, enter = Motion.dropIn(density), exit = Motion.dropOut(density)) {
        if (shown == null) return@AnimatedVisibility
        TurnBanner(
            shown,
            Modifier
                .onSizeChanged { if (isShown) onHeight(with(density) { it.height.toDp() }) }
                .padding(start = insets.start, end = insets.end)
                .statusBarsPadding()
                .padding(start = FLOAT_INSET, top = Space.s, end = FLOAT_INSET, bottom = FLOAT_INSET)
                .widthIn(max = BANNER_MAX_WIDTH),
        )
    }
}

@Composable
private fun RecenterPill(isShown: Boolean, map: GuidanceMapState) {
    AnimatedVisibility(isShown, enter = Motion.popIn, exit = Motion.popOut) {
        MapPill(
            GuidanceCopy.RECENTER,
            Icons.Rounded.MyLocation,
            map::showUser,
            Modifier
                .padding(start = PILL_START, top = FLOAT_INSET, end = FLOAT_INSET, bottom = FLOAT_INSET)
                .testTag(TestTags.NAVIGATION_RECENTER)
                .onGloballyPositioned(map.creditAreas.reserve(TestTags.NAVIGATION_RECENTER)),
        )
    }
}

@Composable
private fun GuidanceControls(
    isShown: Boolean,
    map: GuidanceMapState,
    settings: GuidanceSettings,
    canTurn: Boolean,
    hasVoice: Boolean,
) {
    AnimatedVisibility(isShown, enter = Motion.popIn, exit = Motion.popOut) {
        val density = LocalDensity.current
        val widest = mapToolSize(if (hasVoice) "关语音" else "全程")
        val buttons = Modifier.padding(FLOAT_INSET).onGloballyPositioned(map.creditAreas.reserve("guidance_tools"))
        CornerButtons(buttons.onSizeChanged { size ->
            with(density) {
                // A wrapped column only encroaches on the bottom row of the route.
                val wrapped = size.width > widest.width.roundToPx()
                map.controlInsets = DpSize(minOf(size.width.toDp(), widest.width),
                    if (wrapped) widest.height else 0.dp)
            }
        }) {
            if (canTurn) {
                ControlButton(
                    // The needle points to north on screen.
                    Icons.Rounded.Navigation,
                    if (settings.isHeadingUp) GuidanceCopy.NORTH_UP else GuidanceCopy.HEADING_UP,
                    if (settings.isHeadingUp) "朝北" else "朝前", TestTags.NAVIGATION_ORIENTATION,
                    turn = -map.bearing,
                ) {
                    settings.onHeadingUpChange(!settings.isHeadingUp)
                    map.showUser()
                }
            }
            if (hasVoice) {
                ControlButton(
                    if (settings.isVoiceOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                    if (settings.isVoiceOn) GuidanceCopy.VOICE_OFF else GuidanceCopy.VOICE_ON,
                    if (settings.isVoiceOn) "关语音" else "开语音", TestTags.NAVIGATION_VOICE,
                ) { settings.onVoiceChange(!settings.isVoiceOn) }
            }
            ControlButton(Icons.Rounded.ZoomOutMap, GuidanceCopy.OVERVIEW, "全程", TestTags.NAVIGATION_OVERVIEW, onClick = map::showOverview)
        }
    }
}

/**
 * Buttons one above the other in the corner at the end. Where the height does not do for all of
 * them, as in a split screen, the upper ones stand beside the lower ones, see [cornerSteps].
 */
@Composable
private fun CornerButtons(modifier: Modifier, buttons: @Composable () -> Unit) {
    Layout(buttons, modifier) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val sizes = placeables.map { IntSize(it.width, it.height) }
        val positions = cornerPositions(sizes, constraints.maxHeight, Space.s.roundToPx())
        val width = positions.maxOfOrNull { it.x } ?: 0
        val height = (positions.maxOfOrNull { it.y } ?: 0).coerceAtMost(constraints.maxHeight)
        layout(width, height) {
            placeables.forEachIndexed { index, button ->
                button.placeRelative(width - positions[index].x, height - positions[index].y)
            }
        }
    }
}

/** Distances to the upper start corners, measured from the bottom end of the toolbar. */
internal fun cornerPositions(sizes: List<IntSize>, room: Int, gap: Int): List<IntOffset> {
    val height = sizes.maxOfOrNull { it.height } ?: return emptyList()
    val steps = cornerSteps(sizes.size, room, height, height + gap)
    val widths = IntArray(steps.first().x + 1)
    steps.forEachIndexed { i, cell -> widths[cell.x] = maxOf(widths[cell.x], sizes[i].width) }
    val before = widths.runningFold(0) { x, width -> x + width + gap }
    return steps.mapIndexed { i, cell ->
        IntOffset(before[cell.x] + sizes[i].width, cell.y * (height + gap) + sizes[i].height)
    }
}

/**
 * How many buttons away from the corner each of [count] stands, sideways and up: the last one in the
 * corner itself and the others above it while [room] lasts, then in the next column from below. A
 * button is [side] high, and the next one begins a [step] further on.
 */
internal fun cornerSteps(count: Int, room: Int, side: Int, step: Int): List<IntOffset> {
    val rows = ((room - side) / step + 1).coerceAtLeast(1)
    return List(count) { index ->
        val before = count - 1 - index
        IntOffset(before / rows, before % rows)
    }
}

/** The [label] says what a tap does. Voice and direction get the opposite one with every tap, and a double tap counts once. */
@Composable
private fun ControlButton(icon: ImageVector, label: String, shortLabel: String, tag: String, turn: Float = 0f, onClick: () -> Unit) {
    val isMeant = hasSettledOn(label)
    MapTool(shortLabel, label, { if (isMeant) onClick() }, Modifier.testTag(tag)) {
        Icon(icon, contentDescription = null, tint = LocalAppColors.current.ink, modifier = Modifier.size(Size.icon).rotate(turn))
    }
}

private const val PROBLEM_MILLIS = 8_000L

/** A problem is shown over the map for a while after it comes up; the card keeps it as long as it lasts. */
@Composable
private fun rememberNewProblem(message: String?): String? {
    var isNew by remember(message) { mutableStateOf(message != null) }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        delay(PROBLEM_MILLIS)
        isNew = false
    }
    return message.takeIf { isNew }
}
