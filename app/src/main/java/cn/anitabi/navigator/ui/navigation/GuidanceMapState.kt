package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.MapToolMinimum

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.home.MapControlAreas
import cn.anitabi.navigator.ui.map.GuidanceView
import kotlinx.coroutines.delay

/** How long the map stays where the user has moved it, counted from when the last finger has left it. */
internal const val RETURN_AFTER_MILLIS = 8_000L

/** What the map under guidance looks at, and how it is turned. */
@Stable
internal class GuidanceMapState(
    private val initial: GuidanceView,
    view: GuidanceView = initial,
    returnsByItself: Boolean = false,
) {
    var view by mutableStateOf(view)
        private set
    var bearing by mutableFloatStateOf(0f)
    val creditAreas = MapControlAreas()
    var controlInsets by mutableStateOf(DpSize(MapToolMinimum.width, 0.dp))
    var selectedStops by mutableStateOf(emptyList<String>())

    /** The map was on the user when they moved it, so it goes back to them. From the whole way or during a stay it does not. */
    var returnsByItself by mutableStateOf(returnsByItself)
        private set

    /** Whether a finger is on the map, and how often one has come down on it. */
    var isTouched by mutableStateOf(false)
        private set
    var touches by mutableIntStateOf(0)
        private set

    /** How often [showOverview] was asked for. */
    var overviewRequest by mutableIntStateOf(0)
        private set

    /** The map is neither on the user nor where the screen had put it. */
    val isAway: Boolean get() = view != GuidanceView.FOLLOW && view != initial

    /** Shows the whole way, also when the map is on it already: the user may have walked out of it since. */
    fun showOverview() {
        view = GuidanceView.OVERVIEW
        returnsByItself = false
        overviewRequest++
    }

    fun showUser() {
        view = GuidanceView.FOLLOW
        returnsByItself = false
    }

    fun movedByUser() {
        returnsByItself = returnsByItself || view == GuidanceView.FOLLOW && initial == GuidanceView.FOLLOW
        view = GuidanceView.FREE
    }

    fun touched(isDown: Boolean) {
        if (isDown) touches++
        isTouched = isDown
    }
}

/** Brings the map back to the user a while after they have looked at something else on the way. */
@Composable
internal fun ReturnToUser(map: GuidanceMapState, hasUser: Boolean) {
    LaunchedEffect(map, map.returnsByItself, map.isTouched, map.touches, hasUser, map.selectedStops) {
        if (!map.returnsByItself || map.isTouched || !hasUser || map.selectedStops.isNotEmpty()) return@LaunchedEffect
        delay(RETURN_AFTER_MILLIS)
        map.showUser()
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
    save = { listOf(part, it.view.name, it.returnsByItself) + it.selectedStops },
    restore = { saved ->
        GuidanceView.entries.firstOrNull { it.name == saved.getOrNull(1) && saved.first() == part }
            ?.let { GuidanceMapState(initial, it, returnsByItself = saved.getOrNull(2) == true) }
            ?.apply { selectedStops = saved.drop(3).filterIsInstance<String>() }
    },
)
