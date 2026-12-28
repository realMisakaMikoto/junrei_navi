package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.region.localZoneOf
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.planner.ClockDialog
import cn.anitabi.navigator.ui.planner.DayCalendar
import cn.anitabi.navigator.navigation.NavigationRuntime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
internal fun AddPage(book: Book, journal: Journal, page: Page.Add) {
    val active by NavigationRuntime.state.collectAsState()
    BookList {
        item {
            Notice("已选 ${page.scenes.size} 个地点，可以新建行程或选择已有日期")
            InkButton("创建新行程", { book.open(Page.NewTrip(page.scenes)) }, Modifier.fillMaxWidth())
        }
        items(page.scenes.take(3), key = { "selected-" + it.id }) { site ->
            SceneRow(site, { book.open(Page.View(site)) })
        }
        if (page.scenes.size > 3) item { Notice("还有 ${page.scenes.size - 3} 个地点，分配时可以逐个选择") }
        journal.journeys.forEach { trip ->
            item { SectionTitle(trip.title) }
            itemsIndexed(trip.days, key = { _, day -> day.id }) { index, day ->
                val additions = day.unassigned(page.scenes)
                val guiding = active.isInHand && active.plan?.schedule?.dayId == day.id
                val batch = page.scenes.size > 1
                ListRow("第 ${index + 1} 天 · ${day.date}", {
                    if (guiding || batch || additions.isEmpty()) {
                        book.finishSelection()
                        if (batch && !guiding) book.open(Page.Trip(trip.id))
                        book.open(Page.Day(day.id, if (batch && !guiding) page.scenes else emptyList()))
                    } else book.addToDay(day.id, additions) {
                        book.finishSelection()
                        val current = book.active
                        if (current is Page.Day) current.id = day.id else book.open(Page.Day(day.id))
                    }
                }, subtitle = when {
                    guiding -> "正在导航 · 查看安排"
                    batch -> "从这一天开始分配 · 可新增 ${additions.size} 个地点"
                    additions.isEmpty() -> "已经加入，查看安排"
                    else -> "添加到这一天"
                })
            }
        }
    }
}

@Composable
internal fun NewTripPage(book: Book, page: Page.NewTrip) {
    val zone = remember { localZoneOf(page.sites.map { it.point.coordinate }, book.app.territoryClassifier::classify) ?: ZoneId.systemDefault() }
    var name by rememberSaveable { mutableStateOf(page.sites.firstOrNull()?.let { it.city ?: it.workName }?.plus("巡礼") ?: "") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now(zone).toString()) }
    var length by rememberSaveable { mutableStateOf("2") }
    val days = length.toIntOrNull()?.takeIf { it in 1..365 }
    BookList {
        item {
            PaperField("行程名称", name, { name = it }, "例如 桑名取景之旅")
            DateRow("第一天", date) { date = it }
            PaperField("行程天数", length, { length = it }, "1 至 365", numbers = true, limit = 3)
            if (page.sites.isNotEmpty()) Notice(if (days == 1) "选中的 ${page.sites.size} 个地点会加入这一天"
                else "创建后可把 ${page.sites.size} 个地点分配到不同日期")
            InkButton("创建行程", {
                val start = LocalDate.parse(date)
                val parts = List(days ?: 1) { index ->
                    JournalDay(start.plusDays(index.toLong()).toString(), zone = zone.id)
                        .add(if (days == 1) page.sites else emptyList())
                }
                val trip = Journey(name.trim().ifBlank { "$date 巡礼" }, parts)
                book.commit({ it.save(trip) }) {
                    book.back()
                    book.finishSelection()
                    book.open(Page.Trip(trip.id))
                    book.open(Page.Day(parts.first().id, if (days == 1) emptyList() else page.sites))
                }
            }, Modifier.fillMaxWidth().testTag("create_journey"), enabled = days != null)
        }
    }
}

@Composable
internal fun TripPage(book: Book, journal: Journal, page: Page.Trip) {
    val trip = journal.journeys.find { it.id == page.id } ?: return
    val target = page.choosingFor
    val pending = book.pages.pending[trip.id]
    var query by rememberSaveable { mutableStateOf("") }
    val dates = remember(trip.days, query) {
        trip.days.withIndex().filter { (index, day) ->
            query.isBlank() || day.date.contains(query.trim()) || (index + 1).toString() == query.trim()
        }
    }
    BookList {
        item {
            SectionTitle(trip.title)
            Notice(trip.summary())
            if (pending != null) InkButton("继续分配 ${pending.remaining.size} 个地点", {
                pending.distributing = true
                book.open(pending)
            }, Modifier.fillMaxWidth())
            if (trip.days.size > 7) PaperField("查找日期", query, { query = it }, "输入日期或第几天")
            if (dates.isEmpty()) NoticeAction("没有匹配的日期", "显示全部", { query = "" })
        }
        items(dates, key = { it.value.id }) { (index, day) ->
            val time = listOfNotNull(day.startsAt + " 出发", day.returnBy?.plus(" 回站")).joinToString(" · ")
            val visits = if (day.stops.isEmpty()) "还没有地点 · 点此添加" else day.progress
            ListRow("第 ${index + 1} 天 · ${day.date}", {
                if (target != null) {
                    target.id = day.id
                    book.back()
                } else {
                    val open = pending ?: Page.Day(day.id)
                    open.id = day.id
                    book.open(open)
                }
            },
                subtitle = "$time\n$visits")
        }
        if (target == null) item {
            TextAction("再加一天", { book.edit { current -> current.save(current.journeys.first { it.id == trip.id }.addDay()) } },
                Modifier.fillMaxWidth())
            SectionTitle("出发准备")
            ListRow("离线地图与资料", { book.open(Page.Offline(trip.days.flatMap { it.allSites }.distinctBy { it.id }, trip.title)) })
            ListRow("发给同行", { book.open(Page.Share(trip.id)) }, subtitle = "先预览要带上的内容")
        }
    }
}

@Composable
internal fun DayPage(book: Book, journal: Journal, page: Page.Day, onMap: Boolean = false) {
    val day = journal.day(page.id) ?: return
    val trip = journal.journey(page.id) ?: return
    val selected = remember { book.selected() }
    val active = NavigationRuntime.state.collectAsState().value
    val guiding = active.isInHand && active.plan?.schedule?.dayId == day.id
    if (page.distributing && !guiding) {
        DistributePage(book, page, day, trip, onMap)
        return
    }
    BookList {
        if (!onMap) item {
            SectionTitle(trip.title)
            DayChooser(page, trip)
        }
        if (page.remaining.isNotEmpty() && !guiding) item {
            InkButton("分配已选地点（剩 ${page.remaining.size} 个）", { page.distributing = true },
                Modifier.fillMaxWidth().testTag("journal_distribute"))
        }
        if (day.stops.isEmpty()) item {
            Notice("这一天还没有安排地点")
        }
        itemsIndexed(day.stops, key = { _, stop -> stop.id }) { index, stop ->
            SceneRow(stop.scene, { book.open(Page.View(stop.scene, day.id)) },
                "${stop.statusLabel} · ${stop.minutes} 分", index + 1, trailing =
                    if (guiding || stop.status == StopStatus.REACHED) null else ({
                        TextAction(if (stop.status == StopStatus.SKIPPED) "恢复" else "调整",
                            { book.open(Page.Stop(day.id, stop.id)) })
                    }))
        }
        if (!guiding) item {
            if (onMap) ButtonRow {
                OutlineButton("从地图添加", { book.open(Page.Pick(day.id)) }, Modifier.testTag("journal_day_map_add"))
                OutlineButton("从收藏添加", { book.open(Page.Favorites(day.id)) }, Modifier.testTag("journal_day_favorites"))
            } else {
                ListRow("从收藏添加", { book.open(Page.Favorites(day.id)) })
            }
            if (page.remaining.isEmpty() && selected.isNotEmpty()) {
                ListRow("分配地图已选的 ${selected.size} 个地点", {
                    page.remaining = selected
                    page.distributing = true
                })
            }
            ListRow("添加车站、住宿或其他地点", { book.open(Page.Pin(day.id, Placement.STOP)) })
        }
        item {
            SectionTitle("出发和返程")
            ListRow("${day.startsAt} 出发 · ${day.start?.name ?: "我的位置"}", { book.open(Page.DaySetup(day.id)) },
                subtitle = day.station?.let { "${day.returnBy ?: "不限时间"} 回到 ${it.name}" } ?: "设置出发地、返程车站和截止时间")
            val stays = if (day.dwell == 0) "不停留" else "停留 ${CommonCopy.duration(day.dwell)}"
            Notice("${day.next.size} 个待访地点 · $stays")
            if (guiding) {
                InkButton("调整正在导航的行程", { book.open(Page.Adjust(active.plan.id)) }, Modifier.fillMaxWidth())
            } else if (day.next.isNotEmpty() || day.station != null) {
                InkButton("规划当天路线", { book.plan(day, trip.title) }, Modifier.fillMaxWidth().testTag("plan_day"))
            }
        }
        item {
            if (day.allSites.isNotEmpty()) ListRow("下载当天地图和资料", {
                book.open(Page.Offline(day.allSites, "${trip.title} · ${day.date}"))
            })
        }
    }
}

@Composable
internal fun DaySetupPage(book: Book, journal: Journal, page: Page.DaySetup) {
    val day = journal.day(page.id) ?: return
    val active by cn.anitabi.navigator.navigation.NavigationRuntime.state.collectAsState()
    if (active.isInHand && active.plan?.schedule?.dayId == day.id) {
        Notice("正在带路，返程车站和时间会保留。请在导航中调整余下安排。")
        return
    }
    fun edit(change: (JournalDay) -> JournalDay) = book.edit { it.editDay(day.id, change) }
    BookList {
        item {
            DateRow("巡礼日期", day.date) { value -> edit { it.copy(date = value) } }
            TimeRow("出发时间", day.startsAt) { value -> edit { it.copy(startsAt = value) } }
            val zones = listOf(ZoneId.systemDefault().id, "Asia/Tokyo", "Asia/Shanghai", day.zone).distinct()
            SettingRow("当地时区", { edit { it.copy(zone = zones[(zones.indexOf(it.zone) + 1) % zones.size]) } }, value = day.zone)
            SectionTitle("如何出发")
            ListRow(day.start?.name ?: "从我的位置出发", { book.open(Page.Pin(day.id, Placement.START)) },
                subtitle = "点选出发地 · 默认不分享")
            if (day.start != null) TextAction("改用出发时的位置", { edit { it.copy(start = null) } })
            ButtonRow {
                for ((mode, label) in listOf(TravelMode.WALK to "步行", TravelMode.TRANSIT to "公交", TravelMode.BIKE to "骑行", TravelMode.DRIVE to "驾车")) {
                    TextAction(if (mode == day.mode) "✓ $label" else label, { edit { it.copy(mode = mode) } })
                }
            }
            SectionTitle("返程")
            ListRow(day.station?.name ?: "选择返程车站", { book.open(Page.Pin(day.id, Placement.STATION)) },
                subtitle = "列为固定终点，调整机位时保留")
            if (day.station != null) {
                TimeRow("最晚回站", day.returnBy ?: "18:30") { value -> edit { it.copy(returnBy = value) } }
                if (day.returnBy != null && day.returnBy < day.startsAt) Notice("回站时间早于出发时间，按次日计算。")
                TextAction("取消返程限制", { edit { it.copy(station = null, returnBy = null) } })
            }
            InkButton("完成", book::back, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun TimeRow(label: String, time: String, change: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingRow(label, { editing = true }, value = time)
    if (editing) ClockDialog(label, LocalTime.parse(time), { change(it.toString()); editing = false }, { editing = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRow(label: String, value: String, onSelect: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingRow(label, { editing = true }, value = value)
    if (editing) {
        val picker = rememberDatePickerState(LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { editing = false },
            confirmButton = { DialogAction("确定", {
                picker.selectedDateMillis?.let { onSelect(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                editing = false
            }, enabled = picker.selectedDateMillis != null, primary = true) },
            dismissButton = { DialogAction("取消", { editing = false }) },
        ) { DayCalendar(picker) }
    }
}
