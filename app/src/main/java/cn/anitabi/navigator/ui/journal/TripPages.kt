package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.SelectableDates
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
    val selection = book.draftSites(journal)
    val one = page.scenes.singleOrNull()
    BookList {
        if (page.offerDraft && one != null) item {
            val saved = selection.any { it.id == one.id }
            InkButton(if (saved) "查看选点草稿" else "放入选点草稿",
                { book.collectSites(listOf(one), review = false) }, Modifier.fillMaxWidth().testTag("journal_stash"),
                icon = if (saved) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.PlaylistAdd)
            Notice("可以继续收集地点，再创建行程、按天安排。")
        }
        item {
            val create = { book.open(Page.NewTrip(page.scenes, fromDraft = page.fromDraft)) }
            if (page.offerDraft) OutlineButton("创建新行程", create, Modifier.fillMaxWidth(), icon = Icons.Rounded.Add)
            else {
                Notice("已选 ${page.scenes.size} 个地点，创建行程或选择已有日期后可分批勾选。")
                InkButton("创建新行程", create, Modifier.fillMaxWidth(), icon = Icons.Rounded.Add)
            }
        }
        journal.journeys.forEach { trip ->
            item { SectionTitle(trip.title) }
            itemsIndexed(trip.days, key = { _, day -> day.id }) { index, day ->
                val additions = day.unassigned(page.scenes)
                val guiding = active.isInHand && active.plan?.schedule?.dayId == day.id
                val batch = page.fromDraft || page.scenes.size > 1
                val past = day.isPast(Instant.now())
                PlanLink("第 ${index + 1} 天 · ${day.date}", when {
                    past -> "日期已过 · 查看安排"
                    guiding -> "正在导航 · 查看安排"
                    additions.isEmpty() -> "已经加入，查看安排"
                    batch -> "从草稿多选 · 可添加 ${additions.size} 个地点"
                    else -> "添加到这一天"
                }, Icons.Rounded.DateRange, {
                    fun openDay(sites: List<Scene>) {
                        book.finishSelection()
                        book.open(Page.Trip(trip.id))
                        book.open(Page.Day(day.id, sites))
                    }
                    when {
                        day.isPast(Instant.now()) || guiding || additions.isEmpty() -> openDay(emptyList())
                        page.fromDraft -> openDay(page.scenes)
                        batch -> book.queue(day.id, page.scenes) { openDay(page.scenes) }
                        else -> book.addToDay(day.id, page.scenes) {
                            book.finishSelection()
                            val current = book.active
                            if (current is Page.Day) current.id = day.id
                            else if (current !is Page.View) book.open(Page.Day(day.id))
                        }
                    }
                })
            }
        }
        item { SectionTitle("已选地点 · ${page.scenes.size}") }
        items(page.scenes, key = { "selected-" + it.id }) { site ->
            SceneRow(site, { book.open(Page.View(site)) })
        }
    }
}

@Composable
internal fun NewTripPage(book: Book, page: Page.NewTrip) {
    val zone = remember { localZoneOf(page.sites.map { it.point.coordinate }, book.app.territoryClassifier::classify) ?: ZoneId.systemDefault() }
    val areas by book.app.placeGuide.areas.collectAsState()
    var typedName by rememberSaveable { mutableStateOf<String?>(null) }
    val name = typedName ?: remember(page.sites, areas) {
        val cities = page.sites.map { areas?.city(it.point.coordinate) }.distinct()
        val work = page.sites.map { it.workName }.distinct().singleOrNull()
        (cities.singleOrNull() ?: work ?: page.sites.firstOrNull()?.name)?.plus("巡礼").orEmpty()
    }
    var date by rememberSaveable { mutableStateOf(LocalDate.now(zone).toString()) }
    var length by rememberSaveable { mutableStateOf(if (page.sites.size == 1) "1" else "2") }
    val days = length.toIntOrNull()?.takeIf { it in 1..365 }
    PlanningForm(footer = {
        InkButton("创建行程", {
            val start = LocalDate.parse(date)
            val parts = List(days ?: 1) { index ->
                JournalDay(start.plusDays(index.toLong()).toString(), zone = zone.id)
            }
            val trip = Journey(name.trim().ifBlank { "$date 巡礼" }, parts).queue(page.sites)
            book.commit({ current ->
                require(!parts.first().isPast(Instant.now()))
                val updated = if (page.fromDraft) current.withoutCollected(page.sites) else current
                updated.save(trip)
            }) {
                book.back()
                if (page.fromDraft) book.consumeDraft(page.sites)
                book.finishSelection()
                book.open(Page.Trip(trip.id))
                book.open(Page.Day(parts.first().id, page.sites))
            }
        }, Modifier.fillMaxWidth().testTag("create_journey"), enabled = days != null && LocalDate.parse(date) >= LocalDate.now(zone),
            icon = Icons.Rounded.Add)
    }) {
        item {
            PaperField("行程名称", name, { typedName = it }, "例如 桑名取景之旅")
            DateRow("第一天", date, zone) { date = it }
            PaperField("行程天数", length, { length = it }, "1 至 365", numbers = true, limit = 3)
            if (page.sites.isNotEmpty()) Notice("${page.sites.size} 个地点将存入行程草稿，创建后按天多选。")
        }
    }
}

@Composable
internal fun TripPage(book: Book, journal: Journal, page: Page.Trip) {
    val trip = journal.journeys.find { it.id == page.id } ?: return
    val target = page.choosingFor
    val pending = trip.pending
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
            if (pending.isNotEmpty() && target == null) InkButton("从行程草稿多选 · ${pending.size} 个", {
                val initial = trip.days.firstOrNull { !it.isPast(Instant.now()) && !dayIsGuided(it.id) }
                book.open(Page.Day((initial ?: trip.days.last()).id, pending))
            }, Modifier.fillMaxWidth().testTag("journal_pending"), icon = Icons.AutoMirrored.Rounded.PlaylistAdd)
            if (trip.days.size > 7) PaperField("查找日期", query, { query = it }, "输入日期或第几天")
            if (dates.isEmpty()) NoticeAction("没有匹配的日期", "显示全部", { query = "" })
        }
        items(dates, key = { it.value.id }) { (index, day) ->
            val time = listOfNotNull(day.startsAt + " 出发", day.returnBy?.plus(" 回站")).joinToString(" · ")
            val visits = if (day.stops.isEmpty()) "还没有地点 · 点此添加" else day.progress
            PlanLink("第 ${index + 1} 天 · ${day.date}", "$time\n$visits", Icons.Rounded.CalendarToday, {
                if (target != null) {
                    target.id = day.id
                    book.back()
                } else {
                    book.open(Page.Day(day.id))
                }
            })
        }
        if (target == null) item {
            TextAction("再加一天", { book.edit { current -> current.save(current.journeys.first { it.id == trip.id }.addDay(Instant.now())) } },
                Modifier.fillMaxWidth(), icon = Icons.Rounded.Add)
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
    val draft = book.draftSites(journal)
    val choices = remember(trip, draft) {
        val arranged = trip.days.flatMap { it.stops }.mapTo(hashSetOf()) { it.scene.id }
        (trip.pending + draft.filterNot { it.id in arranged }).distinctBy { it.id }
    }
    val active = NavigationRuntime.state.collectAsState().value
    val guiding = active.isInHand && active.plan?.schedule?.dayId == day.id
    val timed = remember(day) { day.timedStops().associateBy { it.id } }
    val savings = remember(day) { day.next.sumOf { it.minutes } - day.copy(shareVenueTime = true).dwell }
    val retakes = remember(journal.visits) { journal.visits.retakeIds() }
    if (page.distributing && !guiding) {
        DistributePage(book, page, day, trip, onMap)
        return
    }
    BookList {
        if (!onMap) item {
            SectionTitle(trip.title)
            DayChooser(page, trip)
        }
        if (!guiding) item {
            DayActions(book, page, day, trip, choices)
        }
        if (day.stops.isEmpty()) item {
            Notice("这一天还没有安排地点")
        }
        if (!guiding && (savings > 0 || day.shareVenueTime)) item {
            SwitchRow("同一地点共用停留时间", day.shareVenueTime, { share ->
                book.edit { it.editDay(day.id) { current -> current.copy(shareVenueTime = share) } }
            })
            Notice("连续的同地镜头按最长一次停留计算，可节省 $savings 分。每个机位仍可单独到访和补拍。")
        }
        itemsIndexed(day.stops, key = { _, stop -> stop.id }) { index, stop ->
            val duration = timed[stop.id]?.minutes ?: stop.minutes
            val detail = listOfNotNull("待补拍".takeIf { stop.scene.id in retakes }, stop.statusLabel,
                if (duration != stop.minutes && duration == 0) "共用停留" else "$duration 分").joinToString(" · ")
            SceneRow(stop.scene, { book.open(Page.View(stop.scene, day.id)) },
                detail, index + 1, trailing =
                    if (guiding || stop.status == StopStatus.REACHED) null else ({
                        TextAction(if (stop.status == StopStatus.SKIPPED) "恢复" else "调整",
                            { book.open(Page.Stop(day.id, stop.id)) },
                            icon = if (stop.status == StopStatus.SKIPPED) Icons.Rounded.Restore else Icons.Rounded.Edit)
                    }))
        }
        if (!guiding) item {
            if (onMap) ButtonRow(Modifier.padding(vertical = Space.s)) {
                TextAction("从地图添加", { book.open(Page.Pick(day.id)) }, Modifier.testTag("journal_day_map_add"), icon = Icons.Rounded.Map)
                TextAction("从收藏添加", { book.open(Page.Favorites(day.id)) }, Modifier.testTag("journal_day_favorites"), icon = Icons.Rounded.FavoriteBorder)
            } else {
                OutlineButton("从收藏添加", { book.open(Page.Favorites(day.id)) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.FavoriteBorder)
            }
            ListRow("添加地址、车站或其他地点", { book.open(Page.Pin(day.id, Placement.STOP)) })
            ListRow("推荐顺路机位", { book.suggestOuting(day) }, subtitle = "保留必去点，按空余时间补充安排")
        }
        item {
            SectionTitle("出发和返程")
            PlanLink("${day.startsAt} 出发 · ${day.start?.name ?: "我的位置"}",
                day.station?.let { "${day.returnBy ?: "不限时间"} 回到 ${it.name}" } ?: "设置出发地、返程车站和截止时间",
                Icons.Rounded.Schedule, { book.open(Page.DaySetup(day.id)) })
            val stays = if (day.dwell == 0) "不停留" else "停留 ${CommonCopy.duration(day.dwell)}"
            Notice("${day.next.size} 个待访地点 · $stays")
            if (guiding) {
                InkButton("调整正在导航的行程", { book.open(Page.Adjust(active.plan.id)) }, Modifier.fillMaxWidth())
            } else if (day.finished > 0 && (day.next.isNotEmpty() || day.station != null)) {
                Notice("续走只规划余下地点，可用当前位置或重新选出发地。")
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
            DateRow("巡礼日期", day.date, ZoneId.of(day.zone)) { value ->
                edit { current -> current.copy(date = value).takeUnless { it.isPast(Instant.now()) } ?: current }
            }
            if (day.isPast(Instant.now())) Notice("原定日期已过，请重新选择日期。", warning = true)
            TimeRow("出发时间", day.startsAt) { value -> edit { it.copy(startsAt = value) } }
            val zones = listOf(ZoneId.systemDefault().id, "Asia/Tokyo", "Asia/Shanghai", day.zone).distinct()
            SettingRow("当地时区", { edit { it.copy(zone = zones[(zones.indexOf(it.zone) + 1) % zones.size]) } }, value = day.zone)
            SectionTitle("如何出发")
            ListRow(day.start?.name ?: "从我的位置出发", { book.open(Page.Pin(day.id, Placement.START)) },
                subtitle = "点选出发地 · 默认不分享")
            if (day.start != null) TextAction("改用出发时的位置", { edit { it.copy(start = null) } })
            val modes = listOf(TravelMode.WALK, TravelMode.TRANSIT, TravelMode.BIKE, TravelMode.DRIVE)
            PlanChoices(listOf("步行", "公交", "骑行", "驾车"), modes.indexOf(day.mode)) { index -> edit { it.copy(mode = modes[index]) } }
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
    PlanValue(label, time, Icons.Rounded.Schedule) { editing = true }
    if (editing) ClockDialog(label, LocalTime.parse(time), { change(it.toString()); editing = false }, { editing = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRow(label: String, value: String, planningZone: ZoneId? = null, onSelect: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    PlanValue(label, value, Icons.Rounded.DateRange) { editing = true }
    if (editing) {
        val allowed = remember(planningZone) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = planningZone == null ||
                    Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate() >= LocalDate.now(planningZone)
            }
        }
        val initial = planningZone?.let { maxOf(LocalDate.parse(value), LocalDate.now(it)) } ?: LocalDate.parse(value)
        val picker = rememberDatePickerState(initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = allowed)
        DatePickerDialog(
            onDismissRequest = { editing = false },
            confirmButton = { DialogAction("确定", {
                picker.selectedDateMillis?.takeIf(allowed::isSelectableDate)?.let { onSelect(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                editing = false
            }, enabled = picker.selectedDateMillis?.let(allowed::isSelectableDate) == true, primary = true) },
            dismissButton = { DialogAction("取消", { editing = false }) },
        ) { DayCalendar(picker) }
    }
}

@Composable
internal fun RepeatPage(book: Book, plan: cn.anitabi.navigator.core.model.TourPlan) {
    val policy = plan.schedule ?: return
    val sites = remember(plan) { book.resolve(plan) }
    var name by rememberSaveable { mutableStateOf(policy.title + " · 重走") }
    val today = LocalDate.now(ZoneId.of(policy.zone))
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var starts by rememberSaveable { mutableStateOf(policy.startsAt) }
    BookList {
        item {
            Notice("按已保存路线的顺序新建一天，保留原行程、到访和照片。")
            PaperField("新行程名称", name, { name = it }, "例如 周末巡礼")
            DateRow("日期", date, ZoneId.of(policy.zone)) { date = it }
            TimeRow("出发时间", starts) { starts = it }
            if (LocalDate.parse(date) < today) Notice("请选今天或以后的日期。", warning = true)
            InkButton("创建独立行程", {
                val day = plan.repeatDay(sites, date, starts)
                val fresh = Journey(name.trim(), listOf(day))
                book.commit({ require(!day.isPast(Instant.now())); it.save(fresh) }) {
                    book.back()
                    book.openDay(day.id)
                }
            }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && LocalDate.parse(date) >= today)
        }
        itemsIndexed(sites, key = { _, site -> site.id }) { i, site ->
            SceneRow(site, { book.open(Page.View(site)) }, number = i + 1)
        }
    }
}
