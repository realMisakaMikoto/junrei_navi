package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import kotlin.math.abs

/** Drag distance (px) after a long press that moves a stop by one place. */
private const val DRAG_STEP_PX = 48f

/**
 * One stop in the route order: number, name and move buttons. Long press and drag also
 * moves it; TalkBack gets the same moves as custom actions. Fixed start or end stops are locked.
 */
@Composable
internal fun ReorderPointCard(
    point: PilgrimagePoint,
    index: Int,
    locked: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int, Int) -> Unit,
) {
    val c = LocalAppColors.current
    var dragDistance by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier
            .fillMaxWidth()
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
        Row(Modifier.fillMaxWidth().heightIn(min = Size.rowMin), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
                Text(
                    "${index + 1}",
                    color = c.onInk,
                    style = MaterialTheme.typography.labelLarge.merge(NumericTextStyle),
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(Space.m))
            Text(
                point.name,
                style = MaterialTheme.typography.bodyLarge,
                color = c.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (locked) {
                Icon(Icons.Rounded.Lock, contentDescription = PreviewCopy.ORDER_LOCKED, tint = c.inkMuted, modifier = Modifier.size(Size.icon))
                Spacer(Modifier.width(Space.m))
            } else {
                // Buttons stay in place when disabled so the rows line up.
                MoveButton(Icons.Rounded.KeyboardArrowUp, PreviewCopy.MOVE_UP, canMoveUp) { onMove(index, index - 1) }
                MoveButton(Icons.Rounded.KeyboardArrowDown, PreviewCopy.MOVE_DOWN, canMoveDown) { onMove(index, index + 1) }
            }
        }
        HorizontalDivider(color = c.hairline)
    }
}

@Composable
private fun MoveButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    if (enabled) {
        IconAction(icon, label, onClick)
    } else {
        Spacer(Modifier.size(Size.touch))
    }
}

@Composable
internal fun LightSummaryValue(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium.merge(NumericTextStyle),
            maxLines = 2,
            textAlign = TextAlign.Center,
        )
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}
