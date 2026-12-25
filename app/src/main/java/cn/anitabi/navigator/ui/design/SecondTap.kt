package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The second of two quick taps comes sooner than this, and nobody reads new words and taps on them faster. */
internal const val SECOND_TAP_MILLIS = 500L

/** Two taps no further apart than this are meant for the same spot. */
private val SAME_SPOT = 48.dp

/**
 * Whether a button that now stands for [meaning] has done so for long enough that a tap is meant
 * for it. The second tap of two would otherwise undo what the first one has just done. A button that
 * [comesWithPage] waits from the start: the tap that opened its page may have been the first of two.
 */
@Composable
internal fun hasSettledOn(meaning: Any, comesWithPage: Boolean = false): Boolean {
    var settled by remember { mutableStateOf(meaning.takeUnless { comesWithPage }) }
    LaunchedEffect(meaning) {
        if (settled != meaning) delay(SECOND_TAP_MILLIS)
        settled = meaning
    }
    return settled == meaning
}

/**
 * Lets no tap through to what has just come up under the finger. The buttons of a card lie where the
 * last rows of the one before it were, and the second of two taps on such a row would press them.
 * This stays when the moment is over: taken away it would end the swipe that is under way by then.
 */
@Composable
internal fun Modifier.takingNoTapAtFirst(): Modifier {
    val takesTaps by rememberUpdatedState(hasSettledOn(Unit, comesWithPage = true))
    return pointerInput(Unit) { onEveryEvent { if (!takesTaps) it.holdBackDowns() } }
}

/**
 * Tells [taps] of every finger that comes down on the page, on the map as well as on the card, while
 * the card shows [layer].
 */
@Composable
internal fun Modifier.noticingTaps(taps: SecondTaps, layer: Any): Modifier {
    val open by rememberUpdatedState(layer)
    return pointerInput(taps) {
        onEveryEvent { event -> event.firstDown()?.let { taps.noteDown(Touch(it.position, it.uptimeMillis, open), SAME_SPOT.toPx()) } }
    }
}

/**
 * Lets no second tap of two through to the layer that the first one has opened. It would press what
 * has just come to lie under the finger, as the picture of a place whose row was tapped twice. Any
 * other tap is meant, however soon it comes. The page around this is [noticingTaps].
 */
internal fun Modifier.takingNoSecondTap(taps: SecondTaps): Modifier =
    pointerInput(taps) { onEveryEvent { if (taps.isSecond) it.holdBackDowns() } }

/** Hands every event to [act] before anything below gets it. */
private suspend fun PointerInputScope.onEveryEvent(act: (PointerEvent) -> Unit) {
    awaitPointerEventScope { while (true) act(awaitPointerEvent(PointerEventPass.Initial)) }
}

/** The finger that comes down while no other one lies there. */
private fun PointerEvent.firstDown(): PointerInputChange? =
    changes.takeIf { all -> all.none { it.previousPressed } }?.firstOrNull { it.pressed }

/** Without a finger coming down nothing is pressed. All that follows gets through, so a swipe still moves the list. */
private fun PointerEvent.holdBackDowns() = changes.filter { it.changedToDownIgnoreConsumed() }.forEach(PointerInputChange::consume)

/** Remembers the last tap on a page, to tell whether the next one is the second of two on one spot. */
internal class SecondTaps {
    private var first: Touch? = null

    /** The finger that came down last taps for the second time, while another layer has come up. */
    var isSecond = false
        private set

    fun noteDown(touch: Touch, sameSpot: Float) {
        isSecond = first?.let { touch.isSecondTapOf(it, sameSpot) } == true
        if (!isSecond) first = touch
    }
}

/** A finger put down: where on the page, when, and on which layer. */
internal data class Touch(val spot: Offset, val atMillis: Long, val layer: Any)

/** Whether this follows [first] so soon and so close by that it is the second of two taps, while another layer has come up. */
internal fun Touch.isSecondTapOf(first: Touch, sameSpot: Float): Boolean =
    layer != first.layer && atMillis - first.atMillis < SECOND_TAP_MILLIS && (spot - first.spot).getDistance() <= sameSpot
