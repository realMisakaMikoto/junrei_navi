package cn.anitabi.navigator.ui.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** How much larger a row gets in the hand, and how high above the paper it is held. */
private const val LIFT_SCALE = 0.02f
private val LIFT_SHADOW = 12.dp

/** How near the edge of the list a held row makes it scroll, and how fast at the most, for each second. */
private val EDGE_ZONE = 24.dp
private val FASTEST_SCROLL = 720.dp

/** Room the handle takes beside a row's content; the finger may also use the margin beyond it. */
internal val REORDER_HANDLE_WIDTH = Size.touch - ROW_BLEED

/**
 * What lets the rows of [list] be put in another order by hand. [order] holds their keys as they
 * are shown now, [allowed] the places that may change, and [onMove] is told of every place a row
 * passes: where it was and where it is now. A list that persists on release can use [onFinish]
 * to distinguish a completed move from a cancelled gesture.
 */
@Composable
internal fun rememberReorderState(
    list: LazyListState, order: List<Any>, allowed: IntRange,
    onFinish: (Boolean) -> Unit = {}, onMove: (Int, Int) -> Unit,
): ReorderState {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val finish by rememberUpdatedState(onFinish)
    val state = remember(list, density, haptics, touchSlop) {
        with(density) {
            ReorderState(ListWindow(list), EDGE_ZONE.toPx(), FASTEST_SCROLL.toPx(), touchSlop, onFinish = { finish(it) }) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
        }
    }
    val places = remember(order) { order.withIndex().associate { (place, key) -> key to place } }
    SideEffect {
        // A lazy list keeps its first row in sight by its key. It would run after a row that is
        // carried away from there, and push one that is carried there out of its window.
        if (state.update(places, allowed, onMove)) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
    }
    LaunchedEffect(state) { state.run() }
    // Whoever scrolls looks for another row, which may come to rest where the last tap was.
    LaunchedEffect(state) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) state.forgetTap() } }
    return state
}

/**
 * A row a person can carry to another place. A long press anywhere on it lifts it and the handle
 * lifts it at once. Then it follows the finger, and it settles where it is let go.
 * [content] is told whether the row is in the air and leaves [REORDER_HANDLE_WIDTH] free at its
 * end for the [ReorderHandle].
 */
@Composable
internal fun LazyItemScope.ReorderableRow(
    key: Any,
    reorder: ReorderState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    handleAtStart: Boolean = false,
    content: @Composable (inTheAir: Boolean) -> Unit,
) {
    val c = LocalAppColors.current
    val requester = remember { BringIntoViewRequester() }
    val placement = remember(requester) { RowPlacement { requester.bringIntoView() } }
    DisposableEffect(reorder, key, placement) {
        reorder.add(key, placement)
        onDispose { reorder.remove(key, placement) }
    }
    val isHeld = reorder.isHeld(key)
    val isAloft = reorder.isAloft(key)
    KeepInList(isAloft)
    val rise by animateFloatAsState(if (isHeld) 1f else 0f, Motion.control(), label = "lifted row")
    Box(
        // The list moves the others out of the way; the held row goes where the finger is.
        rowMotion(slides = !isAloft)
            .zIndex(if (isAloft) 1f else 0f)
            .bleed(ROW_BLEED)
            .onPlaced { placement.placed(it.positionInParent().y, it.size.height) }
            .bringIntoViewRequester(requester)
            // Give the handle first refusal before a row tap. Nested buttons still get their own taps.
            .then(modifier)
            .then(if (enabled) Modifier.lifting(key, reorder, handleAtStart) else Modifier),
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    translationY = reorder.offsetOf(key)
                    scaleX = 1f + LIFT_SCALE * rise
                    scaleY = 1f + LIFT_SCALE * rise
                }
                .paperShadow(Shapes.row, LIFT_SHADOW * rise)
                .then(if (isAloft) Modifier.background(c.surface, Shapes.row) else Modifier)
                .then(if (rise > 0f) Modifier.border(1.dp, c.hairline.copy(alpha = rise.coerceAtMost(1f)), Shapes.row) else Modifier)
                .padding(horizontal = ROW_BLEED),
        ) { content(isAloft) }
    }
}

/**
 * The mark at the end of a row that says it can be carried, or a lock on one whose place is fixed.
 * It is only a picture: the row itself listens to the finger and speaks to a screen reader.
 */
@Composable
internal fun ReorderHandle(
    enabled: Boolean, modifier: Modifier = Modifier, isLocked: Boolean = false, atStart: Boolean = false,
) {
    val c = LocalAppColors.current
    // Centred on the part of the row that lifts at once, which reaches into the margin.
    val inset = if (atStart) Modifier.padding(end = ROW_BLEED) else Modifier.padding(start = ROW_BLEED)
    Box(modifier.size(REORDER_HANDLE_WIDTH, Size.touch).then(inset), contentAlignment = Alignment.Center) {
        Icon(
            when {
                isLocked -> Icons.Rounded.Lock
                atStart -> Icons.Rounded.DragIndicator
                else -> Icons.Rounded.DragHandle
            },
            contentDescription = null,
            tint = when {
                isLocked -> c.inkFaint
                enabled -> c.inkMuted
                else -> c.surfaceStrong
            },
            modifier = Modifier.size(Size.icon),
        )
    }
}

/**
 * The place of a row in the hand can lie just outside the list's window, where a list no longer
 * keeps its rows. This one is kept until it has settled, or it would drop out of the hand.
 */
@Composable
private fun KeepInList(isAloft: Boolean) {
    val container = LocalPinnableContainer.current
    DisposableEffect(container, isAloft) {
        val pin = if (isAloft) container?.pin() else null
        onDispose { pin?.release() }
    }
}

@Composable
private fun Modifier.lifting(key: Any, reorder: ReorderState, handleAtStart: Boolean): Modifier {
    val haptics = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val left = handleAtStart != isRtl
    return pointerInput(key, reorder, left) {
        carryRows(
            isOnHandle = { if (left) it.x < Size.touch.toPx() else it.x > size.width - Size.touch.toPx() },
            onLift = {
                reorder.lift(key).also { if (it) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
            },
            onDrag = { reorder.drag(key, it) },
            onDrop = { reorder.drop(key, it) },
        )
    }
}

/** Reports a row lifted by its handle or a long press, how far the finger carries it, and its release. */
private suspend fun PointerInputScope.carryRows(
    isOnHandle: (Offset) -> Boolean,
    onLift: () -> Boolean,
    onDrag: (Float) -> Unit,
    onDrop: (completed: Boolean) -> Unit,
) = awaitEachGesture {
    // A finger on one of the row's buttons is theirs: they have consumed it by now.
    val down = awaitFirstDown()
    val lifted = if (isOnHandle(down.position)) down else awaitLongPressOrCancellation(down.id)
    if (lifted == null || !onLift()) return@awaitEachGesture
    down.consume()
    var completed = false
    try {
        completed = drag(lifted.id) { change ->
            onDrag(change.positionChange().y)
            change.consume()
        }
        // The end of the drag is not a tap on anything.
        currentEvent.changes.forEach { if (it.changedToUp()) it.consume() }
    } finally {
        onDrop(completed)
    }
}
