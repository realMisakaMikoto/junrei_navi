package cn.anitabi.navigator.ui.journal

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.journal.JournalDay
import cn.anitabi.navigator.ui.design.*

@Composable
internal fun DeleteStopAction(book: Book, day: JournalDay, stopId: String) {
    var confirming by remember(day, stopId) { mutableStateOf(false) }
    TextAction("删除此站", { confirming = true }, Modifier.testTag("journal_delete_stop"),
        color = LocalAppColors.current.removalInk, icon = Icons.Rounded.DeleteOutline)
    if (confirming) ConfirmStopDeletion(book, day, setOf(stopId), leavePage = true) { confirming = false }
}

@Composable
internal fun ConfirmStopDeletion(book: Book, day: JournalDay, ids: Set<String>, leavePage: Boolean, dismiss: () -> Unit) {
    val selected = day.stops.withIndex().filter { it.value.id in ids }
    val names = selected.joinToString("\n") { (index, stop) ->
        listOfNotNull("第 ${index + 1} 站  ${stop.scene.name}", stop.scene.workName, stop.scene.badge).joinToString(" · ")
    }
    InkDialog(
        onDismissRequest = dismiss,
        title = { Text("从 ${day.date} 删除\n${ids.size} 个地点？") },
        text = { Text("只移出当天安排，保留其他日期、收藏、到访记录和照片\n\n$names") },
        dismissButton = { DialogAction("取消", dismiss) },
        confirmButton = {
            TextAction("确认删除", {
                dismiss()
                var removed = false
                book.commit({ current ->
                    if (dayIsGuided(day.id)) current
                    else current.removeStops(day, ids).also { removed = it !== current }
                }) {
                    if (removed) {
                        if (leavePage) book.back() else book.pages.feedback = null
                    } else book.pages.message = "当天安排已变化，请重新确认要删除的地点"
                }
            }, Modifier.testTag("journal_confirm_delete_stop"), color = LocalAppColors.current.removalInk)
        },
    )
}
