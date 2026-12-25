package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How long a list may still hand on the last steps of a swipe after the finger is gone. */
private const val FRAMES_AFTER_A_SWIPE = 2

/**
 * What a swipe over the card's list does to the card. A card that is not fully open opens with
 * the finger first, and what is left of the swipe scrolls the list; a list pulled down at its top
 * pulls the card down. A fling that runs out at the top of the list leaves the card where it is.
 */
internal class CardScroll(
    private val card: CardHeight,
    private val heights: () -> SheetHeights,
    private val release: (growing: Float) -> Unit,
) : NestedScrollConnection {
    /**
     * A list that is scrolled by a screen reader, or to a row it was asked for, reports the same
     * kind of scroll as one under a finger. Only a finger may move the card.
     */
    private var isTouched = false

    fun fingerDown() {
        isTouched = true
    }

    /** Also lets go of a card whose list went away under the finger and could not say so. */
    fun fingersGone() {
        isTouched = false
        if (card.isHeld) release(0f)
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        take(source, SheetStages.takenBeforeList(available.y, card.px, heights()))

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        take(source, SheetStages.takenAfterList(available.y, card.px, heights()))

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!card.isHeld) return Velocity.Zero
        val isOpen = card.px >= heights().expanded
        release(if (isOpen) 0f else -available.y)
        return if (isOpen) Velocity.Zero else available
    }

    private fun take(source: NestedScrollSource, dy: Float): Offset {
        if (!isTouched || source != NestedScrollSource.UserInput || dy == 0f) return Offset.Zero
        card.dragTo(card.px - dy)
        return Offset(0f, dy)
    }
}

/**
 * Moves the card with a finger, by its list and by every part of it that does not scroll.
 * [onRelease] is told how fast the card was growing when the finger left it.
 */
@Composable
internal fun Modifier.cardGestures(
    card: CardHeight,
    heights: SheetHeights,
    onRelease: (growing: Float) -> Unit,
): Modifier {
    val currentHeights by rememberUpdatedState(heights)
    val release by rememberUpdatedState(onRelease)
    val scope = rememberCoroutineScope()
    val scroll = remember(card) { CardScroll(card, { currentHeights }, { release(it) }) }
    // Drag steps are positive downward; the card grows when it is dragged up.
    val drag = rememberDraggableState { dy -> card.dragTo(currentHeights.clamp(card.px - dy)) }
    return pointerInput(scroll) { watchFingers(scroll, scope) }
        .nestedScroll(scroll)
        .draggable(drag, Orientation.Vertical, onDragStopped = { velocity -> release(-velocity) })
}

private suspend fun PointerInputScope.watchFingers(scroll: CardScroll, scope: CoroutineScope) {
    var leaving: Job? = null
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        leaving?.cancel()
        scroll.fingerDown()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
        } while (event.changes.any { it.pressed })
        leaving = scope.launch {
            repeat(FRAMES_AFTER_A_SWIPE) { withFrameNanos { } }
            scroll.fingersGone()
        }
    }
}
