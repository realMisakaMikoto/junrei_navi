package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * Every part of the trip opens at the top of its card. While one lasts the list stays where the
 * user left it, also when the phone is turned.
 */
@Composable
internal fun rememberPartScroll(part: CardPart): ScrollState {
    // Only a number that tells one part from another is saved, nothing of the route itself.
    val id = part.hashCode()
    return rememberSaveable(id, saver = partScrollSaver(id)) { ScrollState(0) }
}

/**
 * Saves a scroll position together with its part and brings it back for that part alone: the trip
 * goes on while the screen is away, and the next part may have begun in the meantime.
 */
internal fun partScrollSaver(part: Int): Saver<ScrollState, Any> = listSaver(
    save = { listOf(part, it.value) },
    restore = { (savedPart, position) -> ScrollState(position).takeIf { savedPart == part } },
)
