package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.wayAhead
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.navigation.*
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.navigation.rememberNow
import cn.anitabi.navigator.ui.planner.clockAt
import cn.anitabi.navigator.ui.planner.minutesText
import cn.anitabi.navigator.ui.planner.spareTimeText
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.launch

private fun returnLine(plan: TourPlan, time: Instant?): String {
    val by = plan.schedule?.deadline
    if (time == null) return if (by != null) "暂时无法确认返程时间" else "结束时间待确认"
    val zone = plan.schedule?.zone ?: ZoneId.systemDefault().id
    if (by == null) return "预计 ${time.clockAt(zone)} 结束"
    val left = by.epochSecond - time.epochSecond
    val margin = when {
        left < 0 -> "晚 ${abs(left).minutesText()}"
        left == 0L -> "刚好赶上"
        else -> "提前 ${left.spareTimeText()}"
    }
    return "预计 ${time.clockAt(zone)} 回站 · 最晚 ${by.clockAt(zone)} · $margin"
}

@Composable
internal fun NavigationDayTools(plan: TourPlan, state: NavigationRuntimeState) {
    val book = LocalBook.current ?: return
    val p = state.progress ?: return
    val here = p.state == NavigationState.DWELLING || p.state == NavigationState.ARRIVING
    val target = if (here) plan.legs.getOrNull(p.legIndex)?.destinationPointId ?: p.completedPointIds.lastOrNull()
        else plan.wayAhead(p).lastOrNull()?.destinationPointId
    val point = plan.selectedPoints.find { it.id == target }
    val schedule = plan.schedule
    if (here && point != null && schedule?.rules?.get(point.id)?.personal != true) {
        val scene = remember(plan, target) { book.resolve(plan).find { it.id == target } ?: sceneOf(point, plan.anime) }
        ButtonRow {
            OutlineButton("对照拍摄", { book.open(Page.Camera(scene, schedule?.dayId)) })
            OutlineButton("记一笔", { book.open(Page.Write(scene, schedule?.dayId)) })
        }
    }
    val deadline = schedule?.deadline
    if (deadline != null) {
        val now = rememberNow(plan.id)
        val end = state.finishAt(now)
        val risk = end != null && end > deadline || state.connectionNotice != null
        val optional = state.optionalStop()
        Notice(returnLine(plan, end), warning = risk)
        if (risk && optional != null) Notice("建议把可选机位「${optional.name}」改期，先预览回站时间。", warning = true)
    }
    if (state.isRunning && (state.remainingPlaces.isNotEmpty() || p.state == NavigationState.DWELLING)) {
        TextAction(if (here) "延长停留与调整行程" else "跳过、改期或调整顺序",
            { book.open(Page.Adjust(plan.id)) }, Modifier.fillMaxWidth())
    }
}

@Composable
internal fun AdjustmentPage(book: Book, page: Page.Adjust) {
    val context = LocalContext.current.applicationContext
    val current by NavigationRuntime.state.collectAsStateWithLifecycle()
    val journal by book.store.state.collectAsStateWithLifecycle()
    val plan = current.plan
    val status = current.progress
    if (plan == null || status == null || plan.id != page.planId || !current.isRunning) {
        Notice("这段导航已经结束或暂停。")
        return
    }
    val locations = current.remainingPlaces
    val ids = locations.map { it.id }
    val schedule = plan.schedule
    val trip = schedule?.dayId?.let { journal.journey(it) }
    val now = rememberNow(plan.id)
    val otherDays = trip?.days.orEmpty().filter {
        it.id != schedule?.dayId && it.date > schedule?.date.orEmpty() && !it.isPast(now)
    }.sortedBy { it.date }
    var edit by remember(ids, status.state) { mutableStateOf(DayChange(ids)) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember(ids, status.state) { mutableStateOf<ChangePreview?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val frozen = current.lockCurrentTarget
    val original = current.finishAt(now)
    val optional = current.optionalStop()
    val late = schedule?.deadline?.let { limit -> original?.let { it > limit } } == true || current.connectionNotice != null
    val scope = rememberCoroutineScope()
    fun change(next: DayChange) {
        if (busy) return
        edit = next
        preview = null
        problem = null
    }
    fun calculate(request: DayChange) {
        if (busy) return
        val base = current
        busy = true
        preview = null
        problem = null
        scope.launch {
            runCatching { planChange(base, journal, request, book.app.tourPlanner, Instant.now()) }
                .onSuccess { preview = it }
                .onFailure { problem = if (book.app.isOffline()) "离线无法重查路线，原行程已保留。"
                    else "这次调整暂时无法核实，请查看定位或班次后重试。原行程已保留。" }
            busy = false
        }
    }
    fun apply(result: ChangePreview) {
        if (busy) return
        val state = NavigationRuntime.state.value
        if (!result.current(state, book.store.state.value, Instant.now())) {
            calculate(edit)
            problem = "进度或班次已变化，请重新核对预览。"
            return
        }
        busy = true
        book.scope.launch {
            val outcome = runCatching { applyChange(result, book.app.tourRepository, book.store, ServiceGuidance(context)) }
            if (outcome.getOrDefault(false)) {
                if (book.active === page) book.close()
            } else {
                problem = "行程已变化或保存未成功，请重新预览。"
                preview = null
            }
            busy = false
        }
    }
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    SectionTitle("按现在的安排")
                    Notice(returnLine(plan, original), warning = late)
                    if (status.state == NavigationState.DWELLING) {
                        SectionTitle("多留几分钟")
                        Segmented(listOf("不延长", "5 分", "10 分", "20 分"), listOf(0, 5, 10, 20).indexOf(edit.extra),
                            { change(edit.copy(extra = listOf(0, 5, 10, 20)[it])) }, enabled = !busy)
                    }
                    val tooLate = preview?.finish?.let { end -> schedule?.deadline?.let { end > it } } == true
                    if ((late || tooLate) && optional != null && optional.id !in edit.removed && (!frozen || ids.firstOrNull() != optional.id)) {
                        val next = otherDays.filter { it.date > schedule?.date.orEmpty() && it.stops.none { s -> s.scene.id == optional.id } }
                            .minByOrNull { it.date }
                        val suggestion = if (next == null) edit.copy(skip = edit.skip + optional.id)
                            else edit.copy(move = edit.move + (optional.id to next.id))
                        val reason = if (next == null) "今天跳过" else "移到 ${next.date}"
                        Notice("保留所有必去地点和返程站，建议把「${optional.name}」$reason。")
                        OutlineButton("预览推荐方案", { change(suggestion); calculate(suggestion) }, Modifier.fillMaxWidth(), enabled = !busy)
                    }
                    if (frozen) Notice("乘车或使用外部地图期间，当前目的地保持不变。")
                    SectionTitle("剩余地点")
                    if (trip != null && otherDays.isEmpty() && locations.isNotEmpty()) {
                        TextAction("新增一天用于改期", {
                            book.edit { latest ->
                                val target = requireNotNull(latest.journey(schedule.dayId))
                                latest.save(target.addDay(now))
                            }
                            preview = null
                        }, enabled = !busy)
                    }
                }
                items(edit.ordered, key = { it }) { id ->
                    val item = locations.find { it.id == id } ?: return@items
                    val fixed = id == plan.fixedStop() || frozen && id == ids.firstOrNull()
                    val skip = id in edit.removed
                    val moved = edit.move[id]?.let { other -> otherDays.find { it.id == other } }
                    val label = when {
                        moved != null -> "移到 ${moved.date}"
                        skip -> "当天跳过"
                        fixed -> "固定"
                        schedule?.rules?.get(id)?.required == false -> "可选"
                        else -> "必去"
                    }
                    ValueRow(item.name, value = label)
                    if (!fixed) {
                        val index = edit.ordered.indexOf(id)
                        fun move(by: Int) {
                            val order = edit.ordered.toMutableList()
                            order.add(index + by, order.removeAt(index))
                            change(edit.copy(ordered = order))
                        }
                        ChipRow {
                            if (skip) PlainChip("恢复", { change(edit.copy(skip = edit.skip - id, move = edit.move - id)) })
                            else {
                                if (edit.kept.size > 1 || plan.selectedPoints.size > 1) PlainChip("跳过", { change(edit.copy(skip = edit.skip + id)) })
                                if (index > (if (frozen) 1 else 0)) PlainChip("上移", { move(-1) })
                                if (index < edit.ordered.lastIndex && edit.ordered[index + 1] != plan.fixedStop()) PlainChip("下移", { move(1) })
                                otherDays.filter { it.stops.none { stop -> stop.scene.id == id } }.forEach { day ->
                                    PlainChip("改到 ${day.date}", { change(edit.copy(move = edit.move + (id to day.id))) })
                                }
                            }
                        }
                    }
                }
            }
        }
        problem?.let { Notice(it, warning = true) }
        val result = preview
        if (busy) InkProgress(Modifier.fillMaxWidth())
        if (result != null) {
            val affected = locations.filter { it.id in result.change.removed }.joinToString("、") { it.name }
            val delta = listOfNotNull(
                "延长 ${edit.extra} 分".takeIf { edit.extra > 0 },
                "移出今天 · $affected".takeIf { affected.isNotBlank() }, "调整顺序".takeIf { edit.ordered != ids },
            )
            Notice(delta.joinToString(" · "))
            if (edit.kept.isEmpty()) {
                Notice("确认后结束今天的导航 · 改期 ${edit.move.size} 个 · 跳过 ${edit.skip.size} 个")
            } else Notice("调整后 · " + returnLine(result.plan, result.finish))
            ButtonRow {
                OutlineButton("取消", book::back, enabled = !busy)
                InkButton("确认调整", { apply(result) }, enabled = !busy && result.change == edit)
            }
        } else InkButton("预览调整", { calculate(edit) }, Modifier.fillMaxWidth().padding(vertical = Space.s),
            enabled = !busy && edit != DayChange(ids) && (edit.kept.isNotEmpty() || status.completedPointIds.isNotEmpty()))
    }
}
