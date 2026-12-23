package cn.anitabi.navigator.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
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
internal class GuidanceMapState(private val initial: GuidanceView) {
    var view by mutableStateOf(initial)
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
 * the end side, and the way back to the user next to the card. [onBannerHeight] tells how much
 * of the map's top the banner covers.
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
    val banner = navigationBanner(plan, state, rememberNewProblem(state.errorMessage), rememberNow())
    FloatingBanner(banner, insets, Modifier.align(if (wide) Alignment.TopStart else Alignment.TopCenter), onBannerHeight)
    if (kind == NavigationKind.RECOVER) return

    val isAfloat = wide || !insets.expanded
    val bottom = insets.liveBottom + if (wide) Space.l else Space.m
    AnimatedVisibility(
        isAfloat && map.isAway && state.currentLocation != null,
        Modifier.align(Alignment.BottomStart).padding(start = insets.start, bottom = bottom - FLOAT_INSET),
        enter = Motion.popIn,
        exit = Motion.popOut,
    ) {
        MapPill(
            GuidanceCopy.RECENTER,
            Icons.Rounded.MyLocation,
            { map.view = GuidanceView.FOLLOW },
            Modifier
                .padding(start = PILL_START, top = FLOAT_INSET, end = FLOAT_INSET, bottom = FLOAT_INSET)
                .testTag(TestTags.NAVIGATION_RECENTER),
        )
    }
    AnimatedVisibility(isAfloat, Modifier.align(Alignment.BottomEnd), enter = Motion.popIn, exit = Motion.popOut) {
        GuidanceControls(
            map,
            settings,
            canTurn = state.isRunning && kind == NavigationKind.ROAD,
            hasVoice = state.isRunning,
            Modifier.padding(start = FLOAT_INSET, top = FLOAT_INSET, end = insets.end + FLOAT_INSET, bottom = bottom),
        )
    }
}

@Composable
private fun FloatingBanner(banner: NavigationBanner?, insets: SheetInsets, modifier: Modifier, onHeight: (Dp) -> Unit) {
    val density = LocalDensity.current
    LaunchedEffect(banner == null) { if (banner == null) onHeight(0.dp) }
    // It leaves still saying what it said last.
    val shown = rememberLast(banner)
    AnimatedVisibility(banner != null, modifier, enter = Motion.dropIn(density), exit = Motion.dropOut(density)) {
        if (shown == null) return@AnimatedVisibility
        TurnBanner(
            shown,
            Modifier
                .onSizeChanged { if (banner != null) onHeight(with(density) { it.height.toDp() }) }
                .padding(start = insets.start, end = insets.end)
                .statusBarsPadding()
                .padding(start = FLOAT_INSET, top = Space.s, end = FLOAT_INSET, bottom = FLOAT_INSET)
                .widthIn(max = BANNER_MAX_WIDTH),
        )
    }
}

@Composable
private fun GuidanceControls(
    map: GuidanceMapState,
    settings: GuidanceSettings,
    canTurn: Boolean,
    hasVoice: Boolean,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s)) {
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

@Composable
private fun ControlButton(icon: ImageVector, label: String, tag: String, turn: Float = 0f, onClick: () -> Unit) {
    MapButton(label, onClick, Modifier.testTag(tag)) {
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
