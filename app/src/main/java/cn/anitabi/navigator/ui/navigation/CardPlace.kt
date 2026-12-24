package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.design.isLargeText

/** Where the card stands, which decides how much of it can be counted on to be seen. */
internal enum class CardPlace {
    /** Below the map. It can be closed down to its header, and on the road it stays so. */
    BELOW_MAP,

    /** The same in a low window, as in half a split screen, where the card and the next turn share what there is. */
    BELOW_LOW_MAP,

    /** Beside the map, as tall as the window and never closed. */
    BESIDE_MAP,
}

/** What a long turn and the closed card take one above the other, with the button for arriving and the one-time tip. */
private val ROOM_FOR_TURN_AND_TIP = 540.dp

internal fun cardPlace(isBesideMap: Boolean, windowHeight: Dp): CardPlace = when {
    isBesideMap -> CardPlace.BESIDE_MAP
    windowHeight < ROOM_FOR_TURN_AND_TIP -> CardPlace.BELOW_LOW_MAP
    else -> CardPlace.BELOW_MAP
}

/** What is as high in every text size: the bars of the phone, the handle, the strip of map and the room around the buttons. */
private val FRAME_HEIGHT = 160.dp

/** What the header and the buttons take in the ordinary text size. It grows with the text. */
private val WORDS_HEIGHT = 200.dp

/**
 * What the buttons of a trip in a map app take on top of that in text of twice the size. There are
 * two lines of them with long words, and the larger the text, the more lines they break into.
 */
private val MAP_APP_LINES_HEIGHT = 160.dp

/**
 * Whether the window is too low for buttons that stay at the foot of the card. On a phone on its
 * side and in half a split screen, large text leaves no room for them below the header, and the
 * last one would be cut off. They scroll with the rest of the card then.
 */
internal fun isTooLowForFooter(windowHeight: Dp, fontScale: Float, isInMapApp: Boolean = false): Boolean {
    val moreLines = if (isInMapApp) MAP_APP_LINES_HEIGHT * (fontScale - 1f).coerceAtLeast(0f) else 0.dp
    return windowHeight < FRAME_HEIGHT + WORDS_HEIGHT * fontScale + moreLines
}

/** True on the road, where the card stays closed: what has to be seen all the same stands in its header. */
internal fun showsHeaderOnly(plan: TourPlan, state: NavigationRuntimeState, place: CardPlace): Boolean =
    place != CardPlace.BESIDE_MAP && isGuided(state) && navigationKind(plan, state) == NavigationKind.ROAD

/**
 * Whether the closed card has the one-time tip as well. In large text and in a low window it would push
 * the card up over the map and the next turn, so there it waits in the open card.
 */
@Composable
internal fun showsTipInHeader(plan: TourPlan, state: NavigationRuntimeState, place: CardPlace): Boolean =
    showsHeaderOnly(plan, state, place) && place != CardPlace.BELOW_LOW_MAP && !isLargeText()
