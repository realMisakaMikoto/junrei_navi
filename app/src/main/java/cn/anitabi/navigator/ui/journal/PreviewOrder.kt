package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.*

/** Preview pages invalidate their time estimates only after a completed drag. */
internal class PreviewOrder<T>(
    val shown: T, val ids: List<String>, val reorder: ReorderState, val enabled: Boolean,
)

@Composable
internal fun <T> rememberPreviewOrder(
    source: T, list: LazyListState, enabled: Boolean,
    movableIds: (T) -> List<String>, move: (T, Int, Int) -> T, apply: (T) -> Unit,
): PreviewOrder<T> {
    var shown by remember(source, enabled) { mutableStateOf(source) }
    val ids = movableIds(shown)
    val reorder = rememberReorderState(list, ids, ids.indices, onFinish = { completed ->
        if (completed && enabled && shown != source) apply(shown) else shown = source
    }) { from, to -> shown = move(shown, from, to) }
    return PreviewOrder(shown, ids, reorder, enabled)
}

internal fun Modifier.stopMoves(id: String, position: Int, count: Int, reorder: ReorderState) = semantics {
    customActions = listOfNotNull(
        CustomAccessibilityAction(PreviewCopy.MOVE_UP) { reorder.nudge(id, -1); true }.takeIf { position > 0 },
        CustomAccessibilityAction(PreviewCopy.MOVE_DOWN) { reorder.nudge(id, 1); true }.takeIf { position < count - 1 },
    )
}

@Composable
internal fun LazyItemScope.PreviewStop(
    id: String, order: PreviewOrder<*>, content: @Composable () -> Unit,
) {
    val index = order.ids.indexOf(id)
    val sortable = order.ids.size > 1
    val movable = sortable && index >= 0 && order.enabled
    val modifier = Modifier.testTag("preview_stop_$id")
        .then(if (movable) Modifier.stopMoves(id, index, order.ids.size, order.reorder) else Modifier)
    ReorderableRow(id, order.reorder, movable, modifier, handleAtStart = true) { lifted ->
        val c = LocalAppColors.current
        Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs)
            .background(if (lifted) c.planTint else c.surfaceMuted, Shapes.row)
            .padding(end = Space.s), verticalAlignment = Alignment.CenterVertically) {
            if (sortable) ReorderHandle(movable, isLocked = index < 0, atStart = true)
            else Spacer(Modifier.width(Space.s))
            Column(Modifier.weight(1f)) { content() }
        }
    }
}
