package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.navigation.ActiveTourEditUiState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.FutureStopsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction

private val EDITOR_MAX_HEIGHT = 480.dp

/**
 * Reorders, removes or adds the stops after the current target. Reached stops and the
 * current target are not listed; a fixed end stays last and can not be removed.
 */
@Composable
internal fun FutureStopsEditor(
    state: ActiveTourEditUiState,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onSave: () -> Unit,
) {
    val c = LocalAppColors.current
    InkDialog(
        onDismissRequest = { if (!state.isSaving) onDismiss() },
        title = { Text(FutureStopsCopy.TITLE) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = EDITOR_MAX_HEIGHT).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Text(FutureStopsCopy.LOCKED, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
                state.errorMessage?.let { message ->
                    Text(message, color = c.warning, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                }
                SectionTitle(FutureStopsCopy.ORDER)
                if (state.futurePoints.isEmpty()) Text(FutureStopsCopy.EMPTY, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
                state.futurePoints.forEachIndexed { index, point ->
                    FutureStopRow(index, point, state, onMove, onRemove)
                }
                if (state.addablePoints.isNotEmpty()) {
                    SectionTitle(FutureStopsCopy.ADDABLE)
                    state.addablePoints.forEach { point ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(point.name, color = c.ink, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextAction(FutureStopsCopy.ADD, { onAdd(point.id) }, enabled = !state.isSaving)
                        }
                    }
                }
            }
        },
        confirmButton = {
            DialogAction(
                if (state.isSaving) FutureStopsCopy.SAVING else FutureStopsCopy.SAVE,
                onSave,
                enabled = !state.isSaving,
                primary = true,
            )
        },
        dismissButton = { DialogAction(CommonCopy.CANCEL, onDismiss, enabled = !state.isSaving) },
    )
}

@Composable
private fun FutureStopRow(
    index: Int,
    point: PilgrimagePoint,
    state: ActiveTourEditUiState,
    onMove: (Int, Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    val fixedEnd = point.id == state.fixedEndPointId
    val nextIsFixedEnd = state.futurePoints.getOrNull(index + 1)?.id == state.fixedEndPointId
    Column(Modifier.fillMaxWidth().padding(top = Space.xs)) {
        Text(
            buildString {
                append("${index + 1}. ${point.name}")
                if (fixedEnd) append(" · ${FutureStopsCopy.FIXED_END}")
            },
            color = LocalAppColors.current.ink,
            style = MaterialTheme.typography.bodyLarge,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(FutureStopsCopy.UP, { onMove(index, -1) }, enabled = index > 0 && !fixedEnd && !state.isSaving)
            TextAction(
                FutureStopsCopy.DOWN,
                { onMove(index, 1) },
                enabled = index < state.futurePoints.lastIndex && !nextIsFixedEnd && !state.isSaving,
            )
            TextAction(CommonCopy.REMOVE, { onRemove(point.id) }, enabled = !fixedEnd && !state.isSaving)
        }
    }
}
