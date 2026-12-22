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
import androidx.compose.ui.platform.LocalDensity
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
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.ReorderHandle
import cn.anitabi.navigator.ui.design.ReorderState
import cn.anitabi.navigator.ui.design.ReorderableRow
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.design.rememberReorderState

/** From this text size on the arrows stand under a place's name, which needs the row to itself. */
private const val LARGE_TEXT = 1.3f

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
    return rememberReorderState(list, ids, state.movablePlaces(), onMove)
}

/** The places of a new trip in the order they are visited in, to be put in another one by hand. */
internal fun LazyListScope.stopOrder(state: PlannerUiState, reorder: ReorderState) {
    val movable = state.movablePlaces()
    itemsIndexed(state.draftOrder, key = { _, point -> point.id }) { index, point ->
        ReorderStopRow(
            point = point,
            index = index,
            count = state.draftOrder.size,
            isLocked = index !in movable,
            canMoveUp = !state.isLoading && index in movable && index - 1 in movable,
            canMoveDown = !state.isLoading && index in movable && index + 1 in movable,
            reorder = reorder,
        )
    }
}

/**
 * One stop on the line of the order: its number, its name and the ways to move it. The handle or
 * a long press lifts it under the finger, the arrows move it by one place, and a screen reader
 * has the same moves as actions of the row. A fixed start or end is locked.
 */
@Composable
private fun LazyItemScope.ReorderStopRow(
    point: PilgrimagePoint,
    index: Int,
    count: Int,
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
            stateDescription = if (isLocked) PreviewCopy.ORDER_LOCKED else OrderCopy.position(index + 1, count)
            customActions = listOfNotNull(
                CustomAccessibilityAction(PreviewCopy.MOVE_UP) { reorder.nudge(point.id, -1); true }.takeIf { canMoveUp },
                CustomAccessibilityAction(PreviewCopy.MOVE_DOWN) { reorder.nudge(point.id, 1); true }.takeIf { canMoveDown },
            )
        },
    ) { inTheAir ->
        TimelineRow(
            number = index + 1,
            mark = StopMark.AHEAD,
            // Nothing joins a stop in the air to the ones it passes.
            first = inTheAir || index == 0,
            last = inTheAir || index == count - 1,
            minHeight = Size.rowMin,
        ) {
            val arrows: @Composable RowScope.() -> Unit = {
                // Both arrows keep their place on every row; the one with nowhere to go is only a faint mark.
                MoveButton(Icons.Rounded.KeyboardArrowUp, PreviewCopy.MOVE_UP, canMoveUp) { reorder.nudge(point.id, -1) }
                MoveButton(Icons.Rounded.KeyboardArrowDown, PreviewCopy.MOVE_DOWN, canMoveDown) { reorder.nudge(point.id, 1) }
            }
            val arrowsBelow = !isLocked && LocalDensity.current.fontScale >= LARGE_TEXT
            Column(Modifier.weight(1f).padding(vertical = Space.s)) {
                StopName(placeNameOf(point.name))
                // Their icons begin where the name does.
                if (arrowsBelow) Row(Modifier.offset(x = (Size.icon - Size.iconButton) / 2), content = arrows)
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
    Text(place.name, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        Box(Modifier.size(Size.iconButton), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.surfaceStrong, modifier = Modifier.size(Size.icon))
        }
    }
}
