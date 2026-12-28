package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
internal fun AddPage(book: Book, journal: Journal, page: Page.Add) {
    BookList {
        item {
            Notice("已选 ${page.scenes.size} 个地点，每天可分别安排停留时间。")
            InkButton("创建新行程", { book.open(Page.NewTrip(page.scenes)) }, Modifier.fillMaxWidth())
        }
        journal.journeys.forEach { trip ->
            item { SectionTitle(trip.title) }
            items(trip.days, key = { it.id }) { day ->
                val count = day.add(page.scenes).stops.size - day.stops.size
                ListRow(day.date, {
                    book.commit({ it.editDay(day.id) { d -> d.add(page.scenes) } }) {
                        book.back()
                        book.open(Page.Day(day.id))
                    }
                }, subtitle = if (count > 0) "新增 $count 个地点" else "已经加入，查看安排")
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
            if (page.sites.isNotEmpty()) Notice("先把选中的 ${page.sites.size} 个地点放在第一天，点开地点可以改期。")
            InkButton("创建行程", {
                val start = LocalDate.parse(date)
                val parts = List(days ?: 1) { index ->
                    JournalDay(start.plusDays(index.toLong()).toString(), zone = zone.id)
                        .add(if (index == 0) page.sites else emptyList())
                }
                val trip = Journey(name.trim().ifBlank { "$date 巡礼" }, parts)
                book.commit({ it.save(trip) }) {
                    book.back()
                    if (book.active is Page.Add) book.back()
                    book.open(Page.Trip(trip.id))
                }
            }, Modifier.fillMaxWidth().testTag("create_journey"), enabled = days != null)
        }
    }
}

@Composable
internal fun TripPage(book: Book, journal: Journal, page: Page.Trip) {
    val trip = journal.journeys.find { it.id == page.id } ?: return
    BookList {
        item {
            SectionTitle(trip.title)
            Notice(trip.summary())
        }
        items(trip.days, key = { it.id }) { day ->
            val time = listOfNotNull(day.startsAt + " 出发", day.returnBy?.plus(" 回站")).joinToString(" · ")
            val visits = "${day.finished} 已到 · ${day.next.size} 待访"
            ListRow("第 ${trip.days.indexOf(day) + 1} 天 · ${day.date}", { book.open(Page.Day(day.id)) },
                subtitle = "$time\n$visits")
        }
        item {
            TextAction("再加一天", { book.edit { current -> current.save(current.journeys.first { it.id == trip.id }.addDay()) } },
                Modifier.fillMaxWidth())
            SectionTitle("出发准备")
            ListRow("离线地图与资料", { book.open(Page.Offline(trip.days.flatMap { it.allSites }.distinctBy { it.id }, trip.title)) })
            ListRow("发给同行", { book.open(Page.Share(trip.id)) }, subtitle = "先预览要带上的内容")
        }
    }
}

@Composable
internal fun DayPage(book: Book, journal: Journal, page: Page.Day) {
    val day = journal.day(page.id) ?: return
    val trip = journal.journey(page.id) ?: return
    val selected = remember { book.selected() }
    val active = cn.anitabi.navigator.navigation.NavigationRuntime.state.collectAsState().value
    val guiding = active.isInHand && active.plan?.schedule?.dayId == day.id
    BookList {
        item {
            SectionTitle("${trip.title} · ${day.date}")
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
        items(day.stops, key = { it.id }) { stop ->
            val site = stop.scene
            val status = when (stop.status) {
                StopStatus.REACHED -> "已到访"
                StopStatus.SKIPPED -> "已跳过"
                StopStatus.PLANNED -> if (stop.required) "必去" else "可选"
            }
            ListRow(site.name, { book.open(Page.View(site, day.id)) },
                subtitle = listOfNotNull(status, "${stop.minutes} 分", site.badge).joinToString(" · "),
                leading = { SceneThumbnail(site) },
                trailing = {
                    if (!guiding && stop.status != StopStatus.REACHED) TextAction("调整", { book.open(Page.Stop(day.id, stop.id)) })
                })
        }
        item {
            if (!guiding) {
                SectionTitle("加入地点")
                if (selected.isNotEmpty()) ListRow("加入当前选中的 ${selected.size} 个地点", {
                    book.edit { it.editDay(day.id) { d -> d.add(selected) } }
                })
                ListRow("从收藏选镜头", { book.open(Page.Favorites()) })
                ListRow("添加车站、住宿或其他地点", { book.open(Page.Pin(day.id, Placement.STOP)) })
            }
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
