package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import kotlinx.coroutines.launch

internal class DayOrder(
    val day: JournalDay,
    val places: Map<String, Int>,
    val reorder: ReorderState,
    val saving: Boolean,
)

/** Keep drag previews in memory. Commit only the final order, under the journal's write lock. */
@Composable
internal fun rememberDayOrder(
    book: Book, page: Page.Day, source: JournalDay, list: LazyListState, guiding: Boolean,
): DayOrder {
    var shown by remember(source, guiding) { mutableStateOf(source) }
    var saving by remember(source, guiding) { mutableStateOf(false) }
    val ids = remember(shown) { shown.next.map { it.id } }
    val positions = remember(ids) { ids.withIndex().associate { it.value to it.index } }
    val reorder = rememberReorderState(list, ids, ids.indices, onFinish = { completed ->
        val result = shown
        if (!completed || book.active !== page || page.id != source.id || guiding) {
            shown = source
        } else if (result != source) {
            saving = true
            book.pages.work.launch {
                val written = book.store.update { current ->
                    if (dayIsGuided(source.id) || current.day(source.id) != source) current
                    else current.editDay(source.id) { result }
                }
                saving = false
                if (!written || book.store.state.value.day(source.id) != result) {
                    shown = source
                    if (written && book.active === page && page.id == source.id) {
                        book.pages.message = "当天安排已变化，请重新排序。"
                    }
                }
            }
        }
    }) { from, to -> shown = shown.movePending(from, to) }
    return DayOrder(shown, positions, reorder, saving)
}

internal fun LazyListScope.dayStops(book: Book, order: DayOrder, retakes: Set<String>, guiding: Boolean) {
    val day = order.day
    val timed = day.timedStops().associateBy { it.id }
    val sortable = !guiding && order.places.size > 1
    itemsIndexed(day.stops, key = { _, stop -> stop.id }) { index, stop ->
        val duration = timed[stop.id]?.minutes ?: stop.minutes
        val detail = listOfNotNull("待补拍".takeIf { stop.scene.id in retakes }, stop.statusLabel,
            if (duration != stop.minutes && duration == 0) "共用停留" else "$duration 分钟").joinToString(" · ")
        val position = order.places[stop.id]
        val movable = sortable && position != null && !order.saving
        val reorder = order.reorder
        val edit = !guiding && stop.status != StopStatus.REACHED
        val view = { book.open(Page.View(stop.scene, day.id)) }
        val label = when {
            !edit -> "查看镜头详情"
            stop.status == StopStatus.SKIPPED -> "恢复或调整"
            else -> "调整停靠"
        }
        val modifier = Modifier.testTag("journal_stop_${stop.id}")
            .clickable(enabled = !order.saving, onClickLabel = label) {
                if (edit) book.open(Page.Stop(day.id, stop.id)) else view()
            }
            .semantics {
                stateDescription = "第 ${index + 1} 站，共 ${day.stops.size} 站"
            }
            .then(if (movable && position != null) Modifier.stopMoves(stop.id, position, order.places.size, reorder)
                else Modifier)
        ReorderableRow(stop.id, reorder, movable, modifier, handleAtStart = true) { lifted ->
            val c = LocalAppColors.current
            Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs)
                .background(if (lifted) c.planTint else c.surfaceMuted, Shapes.row)
                .border(1.dp, if (lifted) c.planInk else c.hairline, Shapes.row)
                .padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                if (sortable) ReorderHandle(movable, Modifier.testTag("journal_drag_${stop.id}"),
                    isLocked = position == null, atStart = true)
                else Spacer(Modifier.width(Space.m))
                val scene = sceneForRow(stop.scene)
                NumberedScene(scene, index + 1, if (edit) view else null)
                Column(Modifier.weight(1f).padding(horizontal = Space.s)) {
                    Text(scene.name, style = MaterialTheme.typography.titleMedium, color = c.ink)
                    scene.workName?.let { work ->
                        Text(work, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted,
                            maxLines = if (isLargeText()) 2 else 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (edit) c.planInk else c.inkMuted)
                }
                if (!guiding) {
                    var confirming by remember(day) { mutableStateOf(false) }
                    IconAction(Icons.Rounded.Close, "删除第 ${index + 1} 站，${scene.name}",
                        { if (!order.saving && !lifted) confirming = true },
                        Modifier.testTag("journal_delete_${stop.id}"), tint = c.inkMuted)
                    if (confirming) ConfirmStopDeletion(book, day, setOf(stop.id), leavePage = false) { confirming = false }
                }
            }
        }
    }
}

@Composable
internal fun NumberedScene(scene: Scene, number: Int, onView: (() -> Unit)? = null) {
    val c = LocalAppColors.current
    val open = if (onView == null) Modifier else Modifier.clickable(role = Role.Button,
        onClickLabel = "查看镜头详情", onClick = onView).testTag("journal_image_${scene.id}")
    Box(open) {
        DiscoveryImage(scene.point.imageUrl, AnitabiImageVariant.THUMBNAIL,
            Modifier.size(64.dp, 54.dp).clip(Shapes.thumb), compact = true, background = c.surfaceStrong)
        Text(number.toString(), Modifier.offset(x = (-3).dp, y = (-3).dp).background(c.planFill, Shapes.pill)
            .padding(horizontal = Space.xs, vertical = 2.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}
