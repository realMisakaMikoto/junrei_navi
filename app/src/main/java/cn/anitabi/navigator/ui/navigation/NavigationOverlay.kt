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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.MapButton
import cn.anitabi.navigator.ui.design.MapPill
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rememberLast
import cn.anitabi.navigator.ui.map.FRAME_MARGIN
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.sheet.SheetInsets
import kotlinx.coroutines.delay

/** The two choices about guidance that are kept from trip to trip. */
class GuidanceSettings(
    val isVoiceOn: Boolean = true,
    val isHeadingUp: Boolean = true,
    val onVoiceChange: (Boolean) -> Unit = {},
    val onHeadingUpChange: (Boolean) -> Unit = {},
)

/** What the map under guidance looks at, and how it is turned. */
@Stable
internal class GuidanceMapState(private val initial: GuidanceView, view: GuidanceView = initial) {
    var view by mutableStateOf(view)
    var bearing by mutableFloatStateOf(0f)

    /** How often [showOverview] was asked for. */
    var overviewRequest by mutableIntStateOf(0)
        private set

    /** The map is neither on the user nor where the screen had put it. */
    val isAway: Boolean get() = view != GuidanceView.FOLLOW && view != initial

    /** Shows the whole way, also when the map is on it already: the user may have walked out of it since. */
    fun showOverview() {
        view = GuidanceView.OVERVIEW
        overviewRequest++
    }
}

/**
 * How the map is looked at in one part of the trip. It begins as suits that part, and what the user
 * has made of it stays until the next one, also when the phone is turned.
 */
@Composable
internal fun rememberGuidanceMap(planId: String, kind: NavigationKind, isInHand: Boolean): GuidanceMapState {
    val part = "$planId ${kind.key} $isInHand"
    val initial = initialView(kind, isInHand)
    return rememberSaveable(part, saver = guidanceMapSaver(part, initial)) { GuidanceMapState(initial) }
}

/**
 * Saves the view together with the [part] of the trip and brings it back for that part alone: the trip
 * goes on while the screen is away, and the next part may have begun in the meantime.
 */
internal fun guidanceMapSaver(part: String, initial: GuidanceView): Saver<GuidanceMapState, Any> = listSaver(
    save = { listOf(part, it.view.name) },
    restore = { (savedPart, savedView) ->
        GuidanceView.entries.firstOrNull { it.name == savedView && savedPart == part }?.let { GuidanceMapState(initial, it) }
    },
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
internal fun overviewMargins(canComeBack: Boolean): PaddingValues {
    val floating = FLOAT_INSET + Size.touch + MARKER_ROOM
    return PaddingValues(
        start = FRAME_MARGIN,
        top = FRAME_MARGIN,
        end = floating,
        bottom = if (canComeBack) floating else FRAME_MARGIN,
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
    val banner = navigationBanner(plan, state, rememberNewProblem(state.errorMessage), rememberNow())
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
            RecenterPill(isAfloat && map.isAway && state.currentLocation != null) { map.view = GuidanceView.FOLLOW }
        }
        GuidanceControls(
            isAfloat,
            map,
            settings,
            canTurn = state.isRunning && kind == NavigationKind.ROAD,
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
private fun RecenterPill(isShown: Boolean, onClick: () -> Unit) {
    AnimatedVisibility(isShown, enter = Motion.popIn, exit = Motion.popOut) {
        MapPill(
            GuidanceCopy.RECENTER,
            Icons.Rounded.MyLocation,
            onClick,
            Modifier
                .padding(start = PILL_START, top = FLOAT_INSET, end = FLOAT_INSET, bottom = FLOAT_INSET)
                .testTag(TestTags.NAVIGATION_RECENTER),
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
        CornerButtons(Modifier.padding(FLOAT_INSET)) {
            if (canTurn) {
                ControlButton(
                    // The needle points to north on screen.
                    Icons.Rounded.Navigation,
                    if (settings.isHeadingUp) GuidanceCopy.NORTH_UP else GuidanceCopy.HEADING_UP,
                    TestTags.NAVIGATION_ORIENTATION,
                    turn = -map.bearing,
                ) {
                    settings.onHeadingUpChange(!settings.isHeadingUp)
                    map.view = GuidanceView.FOLLOW
                }
            }
            if (hasVoice) {
                ControlButton(
                    if (settings.isVoiceOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                    if (settings.isVoiceOn) GuidanceCopy.VOICE_OFF else GuidanceCopy.VOICE_ON,
                    TestTags.NAVIGATION_VOICE,
                ) { settings.onVoiceChange(!settings.isVoiceOn) }
            }
            ControlButton(Icons.Rounded.ZoomOutMap, GuidanceCopy.OVERVIEW, TestTags.NAVIGATION_OVERVIEW, onClick = map::showOverview)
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
        val side = Size.touch.roundToPx()
        val step = side + Space.s.roundToPx()
        val steps = cornerSteps(placeables.size, constraints.maxHeight, side, step)
        val width = side + step * (steps.maxOfOrNull { it.x } ?: 0)
        // With less room than one button takes it covers what lies above it rather than the card.
        val height = (side + step * (steps.maxOfOrNull { it.y } ?: 0)).coerceAtMost(constraints.maxHeight)
        layout(width, height) {
            placeables.forEachIndexed { index, button ->
                button.placeRelative(width - side - step * steps[index].x, height - side - step * steps[index].y)
            }
        }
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
private fun ControlButton(icon: ImageVector, label: String, tag: String, turn: Float = 0f, onClick: () -> Unit) {
    val isMeant = hasSettledOn(label)
    MapButton(label, { if (isMeant) onClick() }, Modifier.testTag(tag)) {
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
