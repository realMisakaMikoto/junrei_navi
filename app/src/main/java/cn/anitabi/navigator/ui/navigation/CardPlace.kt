package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState

/** Where the card stands, which decides how much of it can be counted on to be seen. */
internal enum class CardPlace {
    /** Below the map. It can be closed down to its header, and on the road it stays so. */
    BELOW_MAP,

    /** Beside the map, as tall as the window and never closed. */
    BESIDE_MAP,
}

internal fun cardPlace(isBesideMap: Boolean): CardPlace = if (isBesideMap) CardPlace.BESIDE_MAP else CardPlace.BELOW_MAP

/** What is as high in every text size: the bars of the phone, the handle, the strip of map and the room around the buttons. */
private val FRAME_HEIGHT = 160.dp

/** What the header and the buttons take in the ordinary text size. It grows with the text. */
private val WORDS_HEIGHT = 200.dp

/**
 * Whether the window is too low for buttons that stay at the foot of the card. On a phone on its
 * side and in half a split screen, large text leaves no room for them below the header, and the
 * last one would be cut off. They scroll with the rest of the card then.
 */
internal fun isTooLowForFooter(windowHeight: Dp, fontScale: Float): Boolean = windowHeight < FRAME_HEIGHT + WORDS_HEIGHT * fontScale

/** True on the road, where the card stays closed: what has to be seen all the same stands in its header. */
internal fun showsHeaderOnly(plan: TourPlan, state: NavigationRuntimeState, place: CardPlace): Boolean =
    place == CardPlace.BELOW_MAP && isGuided(state) && navigationKind(plan, state) == NavigationKind.ROAD
