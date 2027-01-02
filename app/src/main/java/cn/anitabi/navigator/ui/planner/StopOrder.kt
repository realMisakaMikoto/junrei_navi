package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlaceName
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.ui.copy.OrderCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.ReorderHandle
import cn.anitabi.navigator.ui.design.ReorderState
import cn.anitabi.navigator.ui.design.ReorderableRow
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.core.model.endpoints
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TimelineEnd
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.nameLines
import cn.anitabi.navigator.ui.design.rememberReorderState
import cn.anitabi.navigator.ui.design.rowMotion

/** The places in the order that may be moved: a chosen start stays first and a chosen end last. */
internal fun PlannerUiState.movablePlaces(): IntRange {
    val first = if (startPointId != null && draftOrder.firstOrNull()?.id == startPointId) 1 else 0
    val last = draftOrder.lastIndex - if (endPolicy == EndPolicy.FIXED) 1 else 0
    return first..last
}

/** Holds a place of [state] in the air while it is carried to another position of [list]. */
@Composable
internal fun rememberStopOrder(state: PlannerUiState, list: LazyListState, onMove: (Int, Int) -> Unit): ReorderState {
    val ids = remember(state.draftOrder) { state.draftOrder.map(PilgrimagePoint::id) }
    return rememberReorderState(list, ids, state.movablePlaces(), onMove = onMove)
}

/**
 * The places of a new trip in the order they are visited in, to be put in another one by hand. A
 * trip that begins where the user is, or leads back to its start, says so before and after them.
 */
internal fun LazyListScope.stopOrder(state: PlannerUiState, reorder: ReorderState) {
    val movable = state.movablePlaces()
    val goesBack = state.endPolicy == EndPolicy.RETURN_TO_START
    val endpoints = state.schedule.endpoints()
    val numbers = endpoints.numbers(state.draftOrder)
    if (state.startPoint == null) item(key = "order:start") {
        TimelineEnd(state.manualOrigin?.let { "起点 · ${it.name}" } ?: PlannerCopy.START_CURRENT, isStart = true, rowMotion())
    }
    itemsIndexed(state.draftOrder, key = { _, point -> point.id }) { index, point ->
        val isFirst = index == 0 && state.startPoint != null
        val isLast = index == state.draftOrder.lastIndex && !goesBack
        val number = numbers[index]
        if (number == null) {
            TimelineEnd("${endpoints.label(point.id)} · ${placeNameOf(point.name).name}",
                isStart = point.id == endpoints.origin, rowMotion())
        } else if (state.draftOrder.size == 1) {
            OnlyStop(point, isFirst, isLast)
        } else {
            ReorderStopRow(
                point = point,
                number = number,
                count = numbers.count { it != null },
                isFirst = isFirst,
                isLast = isLast,
                isLocked = index !in movable,
                canMoveUp = !state.isLoading && index in movable && index - 1 in movable,
                canMoveDown = !state.isLoading && index in movable && index + 1 in movable,
                reorder = reorder,
            )
        }
    }
    if (goesBack) item(key = "order:back") { TimelineEnd(PlannerCopy.END_BACK, isStart = false, rowMotion()) }
}

/** The one stop of a trip. There is no other to change places with, so it has nothing to move it by. */
@Composable
private fun LazyItemScope.OnlyStop(point: PilgrimagePoint, isFirst: Boolean, isLast: Boolean) {
    TimelineRow(number = 1, StopMark.AHEAD, isFirst, isLast, rowMotion(), Size.rowMin) {
        Column(Modifier.weight(1f).padding(vertical = Space.s).semantics(mergeDescendants = true) {}) {
            StopName(placeNameOf(point.name))
        }
    }
}

/**
 * One stop on the line of the order: its number, its name and the ways to move it. The handle or
 * a long press lifts it under the finger, each tap on an arrow moves it by one place, and a screen
 * reader has the same moves as actions of the row. A fixed start or end is locked.
 */
@Composable
private fun LazyItemScope.ReorderStopRow(
    point: PilgrimagePoint,
    number: Int,
    count: Int,
    isFirst: Boolean,
    isLast: Boolean,
    isLocked: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    reorder: ReorderState,
) {
    val canMove = canMoveUp || canMoveDown
    ReorderableRow(
        key = point.id,
        reorder = reorder,
        enabled = canMove,
        modifier = Modifier.semantics(mergeDescendants = true) {
            stateDescription = if (isLocked) PreviewCopy.ORDER_LOCKED else OrderCopy.position(number, count)
            customActions = listOfNotNull(
                CustomAccessibilityAction(PreviewCopy.MOVE_UP) { reorder.nudge(point.id, -1); true }.takeIf { canMoveUp },
                CustomAccessibilityAction(PreviewCopy.MOVE_DOWN) { reorder.nudge(point.id, 1); true }.takeIf { canMoveDown },
            )
        },
    ) { inTheAir ->
        TimelineRow(
            number = number,
            mark = StopMark.AHEAD,
            // Nothing joins a stop in the air to the ones it passes.
            first = inTheAir || isFirst,
            last = inTheAir || isLast,
            minHeight = Size.rowMin,
        ) {
            val arrows: @Composable RowScope.() -> Unit = {
                // Both arrows keep their place on every row; the one with nowhere to go is only a faint mark.
                MoveButton(Icons.Rounded.KeyboardArrowUp, PreviewCopy.MOVE_UP, canMoveUp) { reorder.tapArrow(point.id, -1) }
                MoveButton(Icons.Rounded.KeyboardArrowDown, PreviewCopy.MOVE_DOWN, canMoveDown) { reorder.tapArrow(point.id, 1) }
            }
            // In large text the name needs the row to itself.
            val arrowsBelow = !isLocked && isLargeText()
            Column(Modifier.weight(1f).padding(vertical = Space.s)) {
                StopName(placeNameOf(point.name))
                // Their icons begin where the name does.
                if (arrowsBelow) Row(Modifier.offset(x = (Size.icon - Size.touch) / 2), content = arrows)
            }
            if (!isLocked && !arrowsBelow) arrows()
            // The row itself tells a screen reader that its place is fixed.
            ReorderHandle(enabled = canMove, isLocked = isLocked)
        }
    }
}

@Composable
private fun StopName(place: PlaceName) {
    val c = LocalAppColors.current
    Text(place.name, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
    place.work?.let { work ->
        Text(work, style = MaterialTheme.typography.labelMedium, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MoveButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    if (enabled) {
        IconAction(icon, label, onClick, tint = c.inkMuted)
    } else {
        // Nothing to press and nothing to read aloud: TalkBack offers only the moves that exist.
        Box(Modifier.size(Size.touch), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.surfaceStrong, modifier = Modifier.size(Size.icon))
        }
    }
}
