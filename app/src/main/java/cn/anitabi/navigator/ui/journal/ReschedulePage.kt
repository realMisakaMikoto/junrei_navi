package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.navigation.rememberNow
import java.time.Instant

@Composable
internal fun DayActions(book: Book, page: Page.Day, day: JournalDay, trip: Journey, choices: List<Scene>) {
    val canPlan = day.next.isNotEmpty() || day.station != null
    if (choices.isEmpty() && !canPlan) return
    val ready = hasSettledOn(page.key to day.id, comesWithPage = true)
    ButtonRow {
        if (choices.isNotEmpty()) {
            val label = if (canPlan) "草稿添加" else "从草稿添加"
            PlanButton("$label · ${choices.size}", { if (ready) page.startPicking(choices) },
                Modifier.testTag("journal_distribute"), icon = Icons.Rounded.Add)
        }
        if (canPlan) {
            val label = when {
                day.finished > 0 -> if (choices.isEmpty()) "续走剩余路线" else "续走路线"
                choices.isEmpty() -> "规划当天路线"
                else -> "规划路线"
            }
            PlanButton(label, { if (ready) book.plan(day, trip.title) }, Modifier.testTag("plan_day"),
                icon = Icons.Rounded.Route, secondary = choices.isNotEmpty())
        }
    }
}

@Composable
internal fun DaySummary(book: Book, day: JournalDay, trip: Journey, busy: Boolean) {
    val c = LocalAppColors.current
    val number = trip.days.indexOfFirst { it.id == day.id } + 1
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Space.xs)) {
            Text("第 $number 天 · ${day.stops.size} 站", style = MaterialTheme.typography.titleMedium, color = c.ink)
            Text("${day.startsAt} 出发 · 停留 ${day.dwell} 分钟", style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
        }
        PlanButton("多选", { book.open(Page.ManageStops(day.id)) }, Modifier.testTag("journal_move"),
            enabled = !busy, icon = Icons.Rounded.Checklist, secondary = true)
    }
}

@Composable
internal fun SelectionHeader(count: Int, total: Int, onSelectAll: (Boolean) -> Unit) {
    val all = count > 0 && count == total
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
        Text(if (all && isLargeText()) "已选 $count" else "已选 $count / $total", Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium, color = LocalAppColors.current.ink)
        SelectAllAction(all, enabled = total > 0) { onSelectAll(!all) }
    }
}

@Composable
internal fun ManageStopsPage(book: Book, journal: Journal, page: Page.ManageStops) {
    val source = journal.day(page.dayId) ?: return
    val trip = journal.journey(page.dayId) ?: return
    val runtime by NavigationRuntime.state.collectAsState()
    val guided = runtime.plan?.schedule?.dayId.takeIf { runtime.isInHand }
    if (source.id == guided) {
        Notice("正在导航，请在导航中调整这一天", warning = true)
        return
    }
    val candidates = source.next
    if (!page.choosingDate) {
        val selected = source.stops.filter { it.id in page.ids }
        val ids = selected.mapTo(linkedSetOf()) { it.id }
        val locked = selected.any { it.status != StopStatus.PLANNED }
        var confirming by remember(source) { mutableStateOf(emptySet<String>()) }
        if (confirming.isNotEmpty()) ConfirmStopDeletion(book, source, confirming, leavePage = true) {
            confirming = emptySet()
        }
        PlanningForm(header = {
            SelectionHeader(ids.size, source.stops.size) { all ->
                page.ids = if (all) source.stops.mapTo(linkedSetOf()) { it.id } else emptySet()
            }
        }, footer = {
            if (locked) Notice("已到访或已跳过的地点不能改期", warning = true)
            ButtonRow {
                TextAction("删除", { confirming = ids }, Modifier.testTag("delete_selected"),
                    enabled = ids.isNotEmpty(), icon = Icons.Rounded.DeleteOutline, color = LocalAppColors.current.removalInk)
                PlanButton(if (ids.isEmpty()) "批量改期" else "批量改期 · ${ids.size}", {
                    page.ids = ids
                    page.choosingDate = true
                }, Modifier.testTag("move_choose_date"), enabled = ids.isNotEmpty() && !locked,
                    icon = Icons.Rounded.EventRepeat)
            }
        }) {
            item { Notice("${source.date} · 选择要改期或删除的地点") }
            itemsIndexed(source.stops, key = { _, stop -> stop.id }) { index, stop ->
                SceneCheckRow(stop.scene, stop.id in ids, "move_pick_${stop.id}",
                    onCheck = { page.ids = if (it) ids + stop.id else ids - stop.id },
                    detail = "${stop.statusLabel} · ${stop.minutes} 分钟", number = index + 1)
            }
        }
        return
    }

    val picked = candidates.filter { it.id in page.ids }
    val ids = picked.mapTo(linkedSetOf()) { it.id }
    val now = rememberNow()
    val places = picked.mapTo(hashSetOf()) { it.scene.id }
    fun blocked(day: JournalDay): String? = when {
        day.isPast(now) -> "日期已过"
        day.id == guided -> "正在导航"
        day.allSites.any { it.id in places } -> "当天已有所选地点，请换一天或取消重复项"
        else -> null
    }
    // Preview the next day without writing an empty one if the user goes back.
    val extra = remember(trip.days, page) { trip.addDay(now).days.last().copy(id = page.newDayId) }
    val target = (trip.days + extra).find { it.id == page.target && it.id != source.id && blocked(it) == null }
    val ready = hasSettledOn(page.choosingDate to page.target)
    PlanningForm(footer = {
        PlanButton(if (target == null) "请选择新日期" else "确认移至 ${target.date}", {
            if (target != null && ready) book.moveSelected(page, source, ids, target, addDay = target == extra)
        }, Modifier.fillMaxWidth().testTag("move_confirm"), enabled = target != null && ids.isNotEmpty() && ids == page.ids,
            icon = Icons.Rounded.EventRepeat)
    }) {
        item { Notice("从 ${source.date} 移动 ${ids.size} 个地点，追加到新日期的末尾。") }
        itemsIndexed(trip.days, key = { _, d -> d.id }) { index, day ->
            if (day.id != source.id) {
                val reason = blocked(day)
                ChoiceRow("第 ${index + 1} 天 · ${day.date}", day == target, { page.target = day.id },
                    Modifier.testTag("move_date_$index"), enabled = reason == null, framed = true,
                    subtitle = reason ?: "原有 ${day.stops.size} 个 · 合计 ${day.stops.size + ids.size} 个")
            }
        }
        item {
            ChoiceRow("再加一天 · ${extra.date}", extra == target, { page.target = extra.id },
                Modifier.testTag("move_new_day"), framed = true, subtitle = "确认改期时创建第 ${trip.days.size + 1} 天")
        }
    }
}

/** Validate again under JournalStore's write lock. A new navigation session or edit cancels the entire move. */
private fun Book.moveSelected(page: Page.ManageStops, source: JournalDay, ids: Set<String>, target: JournalDay, addDay: Boolean) {
    var moved = false
    commit({ current ->
        val trip = current.journey(source.id) ?: return@commit current
        if (current.day(source.id) != source || (!addDay && current.day(target.id) != target) ||
            dayIsGuided(source.id) || dayIsGuided(target.id) || target.isPast(Instant.now())) return@commit current
        if (addDay && trip.days.any { it.date >= target.date }) return@commit current
        val plan = if (addDay) trip.copy(days = trip.days + target) else trip
        val updated = plan.moveStops(source.id, ids, target.id)
        moved = updated != plan
        if (moved) current.save(updated) else current
    }) {
        if (moved) {
            page.choosingDate = false
            back()
            (active as? Page.Day)?.id = target.id
            pages.feedback = BookFeedback("已移动 ${ids.size} 个地点到 ${target.date}", "查看原日期", target.id) {
                (active as? Page.Day)?.id = source.id
            }
        } else pages.message = "安排已变化，请重新选择地点和日期。"
    }
}
