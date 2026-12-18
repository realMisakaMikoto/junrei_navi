package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import kotlin.math.abs

/** Drag distance (px) after a long press that moves a stop by one place. */
private const val DRAG_STEP_PX = 48f

/**
 * One stop on the line of the route order: number, name and move buttons. Long press and drag
 * also moves it; TalkBack gets the same moves as custom actions. Fixed start or end stops are
 * locked.
 */
@Composable
internal fun ReorderStopRow(
    point: PilgrimagePoint,
    index: Int,
    last: Boolean,
    locked: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalAppColors.current
    var dragDistance by remember { mutableFloatStateOf(0f) }
    TimelineRow(
        number = index + 1,
        mark = StopMark.AHEAD,
        first = index == 0,
        last = last,
        minHeight = Size.rowMin,
        modifier = modifier
            .semantics {
                if (locked) stateDescription = PreviewCopy.ORDER_LOCKED
                customActions = listOfNotNull(
                    CustomAccessibilityAction(PreviewCopy.MOVE_UP) { onMove(index, index - 1); true }.takeIf { canMoveUp },
                    CustomAccessibilityAction(PreviewCopy.MOVE_DOWN) { onMove(index, index + 1); true }.takeIf { canMoveDown },
                )
            }
            .pointerInput(index, locked) {
                if (locked) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragEnd = { dragDistance = 0f },
                    onDragCancel = { dragDistance = 0f },
                ) { change, dragAmount ->
                    change.consume()
                    dragDistance += dragAmount.y
                    if (abs(dragDistance) >= DRAG_STEP_PX) {
                        onMove(index, index + if (dragDistance > 0) 1 else -1)
                        dragDistance = 0f
                    }
                }
            },
    ) {
        Text(
            point.name,
            style = MaterialTheme.typography.bodyLarge,
            color = c.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = Space.s),
        )
        if (locked) {
            Icon(Icons.Rounded.Lock, contentDescription = PreviewCopy.ORDER_LOCKED, tint = c.inkFaint, modifier = Modifier.size(Size.icon))
            Spacer(Modifier.width(Space.m))
        } else {
            // Both arrows keep their place on every row; the one with nowhere to go is only a faint mark.
            MoveButton(Icons.Rounded.KeyboardArrowUp, PreviewCopy.MOVE_UP, canMoveUp) { onMove(index, index - 1) }
            MoveButton(Icons.Rounded.KeyboardArrowDown, PreviewCopy.MOVE_DOWN, canMoveDown) { onMove(index, index + 1) }
        }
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

/** One number of a short row of numbers, with the word for it underneath. */
@Composable
internal fun SummaryValue(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Column(modifier) {
        Text(value, color = c.ink, style = MaterialTheme.typography.titleMedium.merge(NumericTextStyle), maxLines = 2)
        Text(label, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}
