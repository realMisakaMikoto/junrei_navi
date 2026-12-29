package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.copy.CommonCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import java.util.Locale

internal fun GeoPoint.numbers() = "%.6f, %.6f".format(Locale.ROOT, latitude, longitude)

internal fun coordinates(input: String): GeoPoint? {
    val parts = input.trim().split(Regex("[,，\\s]+"))
    if (parts.size != 2) return null
    return runCatching { GeoPoint(parts[0].toDouble(), parts[1].toDouble()) }.getOrNull()
}

@Composable
internal fun PinPage(book: Book, journal: Journal, page: Page.Pin) {
    val day = journal.day(page.day) ?: return
    val old = when (page.role) {
        Placement.START -> day.start
        Placement.STATION -> day.station
        Placement.STOP -> null
    }
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var location by rememberSaveable { mutableStateOf(old?.point?.coordinate?.numbers().orEmpty()) }
    var hidden by rememberSaveable { mutableStateOf(page.role != Placement.STATION) }
    val chosen = book.pages.pin
    LaunchedEffect(chosen) {
        if (chosen != null) {
            location = chosen.numbers()
            if (name.isBlank()) name = if (page.role == Placement.START) "地图起点" else "地图选点"
            book.pages.pin = null
        }
    }
    val coordinate = remember(location) { coordinates(location) }
    val stable = hasSettledOn(advanced)
    val anchor = rememberLookupCenter(journal.journey(day.id)?.pickCenter(day) ?: book.here ?: book.at, coordinate)
    val state by book.discovery.state.collectAsState()
    val points = state.data.snapshot
    val close by produceState<List<Scene>>(emptyList(), points, coordinate) {
        value = emptyList()
        if (points != null && coordinate != null) value = withContext(Dispatchers.Default) {
            val works = points.subjects.associateBy { it.id }
            points.points.asSequence().map { it to TourOptimizer.haversineMeters(coordinate, it.coordinate) }
                .filter { it.second <= 1000.0 && it.first.loadedName != null }.sortedBy { it.second }
                .distinctBy { it.first.displayName }.take(3).map { it.first.asScene(works[it.first.subjectId]) }.toList()
        }
    }
    BookList {
        item {
            PaperField("地点名称或地址", name, { name = it }, if (page.role == Placement.STATION) "例如 桑名站" else "例如 街道门牌号或集合地点")
            WebPlaceSearch(book.app.placeSearch, name, anchor, "选用这个地点") { site ->
                name = site.name
                location = site.point.coordinate.numbers()
                advanced = false
            }
            if (coordinate != null) Notice("已选位置 · ${coordinate.numbers()}")
            if (advanced) PaperField("纬度、经度", location, { location = it }, "35.065, 136.691")
            ButtonRow {
                TextAction("在地图上选", book::pickOnMap)
                TextAction("用我的位置", { book.here?.let {
                    location = it.numbers()
                    if (name.isBlank()) name = "我的位置"
                } }, enabled = book.here != null)
            }
            TextAction(if (advanced) "收起坐标" else "手动输入坐标", { if (stable) advanced = !advanced })
            if (page.role == Placement.START) Notice("出发地仅自己可见，同行副本不会包含它。")
            if (page.role == Placement.STOP) SwitchRow("分享时隐藏这个地点", hidden, { hidden = it })
            if (location.isNotEmpty() && coordinate == null) Notice("请先填纬度，再填经度，或直接点选地图。", warning = true)
            InkButton("保存地点", {
                val site = personalPlace(name.trim(), coordinate ?: return@InkButton)
                book.commit({ state ->
                    state.editDay(day.id) { latest ->
                        when (page.role) {
                            Placement.START -> latest.copy(start = site)
                            Placement.STATION -> latest.copy(station = site, returnBy = latest.returnBy ?: "18:30")
                            Placement.STOP -> latest.copy(stops = latest.stops + DayStop(site, hidden = hidden))
                        }
                    }
                })
            }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && coordinate != null)
        }
        item {
            if (page.role == Placement.START && day.next.isNotEmpty()) {
                val first = day.next.first().scene
                ListRow("从第一站出发", {
                    name = first.name
                    location = first.point.coordinate.numbers()
                }, subtitle = first.name)
            }
            Destinations(book, name, anchor, page.role == Placement.STATION) { place ->
                name = place.label
                location = place.coordinate.numbers()
                advanced = false
            }
        }
        if (coordinate != null && close.isNotEmpty()) {
            item { SectionTitle("落针附近的机位") }
            items(close, key = { "close-" + it.id }) { scene ->
                val distance = TourOptimizer.haversineMeters(coordinate, scene.point.coordinate)
                SceneRow(scene, { book.open(Page.View(scene)) }, "直线 " + CommonCopy.distance(distance))
            }
        }
        val choices = journal.journeys.flatMap { trip -> trip.days.flatMap { it.allSites } }.filter { it.personal }.distinctBy { it.point.coordinate }
        if (choices.isNotEmpty()) item { SectionTitle("用过的地点") }
        items(choices, key = { it.id }) { site ->
            ListRow(site.name, { name = site.name; location = site.point.coordinate.numbers() }, subtitle = site.point.coordinate.numbers())
        }
    }
}

@Composable
internal fun StopPage(book: Book, journal: Journal, page: Page.Stop) {
    val trip = journal.journey(page.day) ?: return
    val day = journal.day(page.day) ?: return
    val index = day.stops.indexOfFirst { it.id == page.id }
    val stop = day.stops.getOrNull(index) ?: return
    var minutes by rememberSaveable { mutableStateOf(stop.minutes.toString()) }
    var must by rememberSaveable { mutableStateOf(stop.required) }
    var hidden by rememberSaveable { mutableStateOf(stop.hidden) }
    val time = minutes.toIntOrNull()
    val pending = stop.status == StopStatus.PLANNED
    var changingDate by rememberSaveable { mutableStateOf(false) }
    val now = cn.anitabi.navigator.ui.navigation.rememberNow(page.key)
    val dateButtonReady = hasSettledOn(changingDate)
    fun confirm(move: Int = 0, skip: Boolean = false, other: String? = null) {
        if (dayIsGuided(day.id) || other != null && dayIsGuided(other)) {
            book.pages.message = "正在导航，请在导航中调整这一天"
            return
        }
        if (other != null && trip.days.none { it.id == other && !it.isPast(java.time.Instant.now()) }) {
            book.pages.message = "请选择今天或以后仍可到访的日期"
            return
        }
        book.commit({ current ->
            val latest = current.journey(day.id) ?: return@commit current
            if (other != null) require(latest.days.any { it.id == other && !it.isPast(java.time.Instant.now()) })
            val updated = latest.edit(day.id) { source ->
                val order = source.stops.toMutableList()
                val rank = order.indexOfFirst { it.id == stop.id && it.status != StopStatus.REACHED }
                if (rank < 0) return@edit source
                val item = order.removeAt(rank)
                order.add((rank + move).coerceIn(0, order.size), item.copy(
                    minutes = time ?: stop.minutes, required = must, hidden = hidden,
                    status = if (skip) StopStatus.SKIPPED else StopStatus.PLANNED,
                ))
                source.copy(stops = order)
            }
            current.save(if (other == null) updated else updated.moveStop(stop.id, other))
        }) {
            book.back()
            val parent = book.active as? Page.Day
            if (other != null && parent?.id == day.id) parent.id = other
        }
    }
    BookList {
        item {
            SceneRow(stop.scene, { book.open(Page.View(stop.scene, day.id)) }, day.date, index + 1)
            if (pending && trip.days.size > 1) {
                OutlineButton(if (changingDate) "取消改期" else "改到另一天", {
                    if (dateButtonReady) changingDate = !changingDate
                }, Modifier.fillMaxWidth(), enabled = time != null)
            }
        }
        if (pending && changingDate) items(trip.days.filterNot { it.id == day.id }, key = { it.id }) { target ->
            val exists = target.stops.any { it.scene.id == stop.scene.id }
            val guiding = dayIsGuided(target.id)
            ChoiceRow(target.date, false, { confirm(other = target.id) }, subtitle = when {
                target.isPast(now) -> "日期已过"
                guiding -> "正在导航"
                exists -> "已有这个地点"
                else -> "移到当天末尾"
            }, enabled = !target.isPast(now) && !exists && !guiding && time != null)
        }
        item {
            PaperField("停留分钟", minutes, { minutes = it }, "0 至 999", numbers = true, limit = 3)
            ButtonRow {
                TextAction("不停留", { minutes = "0" })
                TextAction("15 分", { minutes = "15" })
                TextAction("多留 10 分", { minutes = ((time ?: 0) + 10).coerceAtMost(999).toString() })
            }
            SwitchRow("必去地点", must, { must = it })
            SwitchRow("分享时隐藏", hidden, { hidden = it })
            InkButton(if (pending) "保存调整" else "恢复到当天", { confirm() }, Modifier.fillMaxWidth(), enabled = time != null)
            if (pending) {
                SectionTitle("调整顺序")
                ButtonRow {
                    TextAction("上移一位", { confirm(move = -1) }, enabled = index > 0 && day.stops[index - 1].status != StopStatus.REACHED)
                    TextAction("下移一位", { confirm(move = 1) }, enabled = index < day.stops.lastIndex && day.stops[index + 1].status != StopStatus.REACHED)
                }
            }
            ButtonRow {
                if (pending) TextAction("当天跳过，保留记录", { confirm(skip = true) })
                DeleteStopAction(book, day, stop, index + 1, inEditor = true)
            }
        }
    }
}

@Composable
internal fun DeleteStopAction(book: Book, day: JournalDay, stop: DayStop, number: Int, inEditor: Boolean = false) {
    var confirming by remember(day.id, day.date, stop) { mutableStateOf(false) }
    val tag = if (inEditor) "journal_delete_stop" else "journal_delete_${stop.id}"
    TextAction(
        if (inEditor) "删除此站" else "删除",
        { confirming = true },
        Modifier.testTag(tag).semantics { contentDescription = "删除第 $number 站，${stop.scene.name}" },
        color = LocalAppColors.current.warning,
    )
    if (!confirming) return
    InkDialog(
        onDismissRequest = { confirming = false },
        title = { Text("删除第 $number 站？") },
        text = {
            val details = listOfNotNull(stop.scene.workName, stop.scene.badge).joinToString(" · ")
            val place = listOfNotNull("${day.date} · ${stop.scene.name}", details.takeIf { it.isNotBlank() }).joinToString("\n")
            Text("$place\n\n只删除当天这一站，保留收藏、到访记录和其他日期的安排。")
        },
        confirmButton = {
            DialogAction("确认删除", {
                confirming = false
                book.commit({ current ->
                    if (dayIsGuided(day.id)) current else current.removeStop(day.id, stop)
                }) {
                    val stillPresent = book.store.state.value.day(day.id)?.stops?.any { it.id == stop.id } == true
                    when {
                        stillPresent && dayIsGuided(day.id) -> book.pages.message = "正在导航，请在导航中调整这一天"
                        stillPresent -> book.pages.message = "这一站已更新，请核对后再删除"
                        inEditor -> book.back()
                    }
                }
            }, Modifier.testTag("journal_confirm_delete_stop"), warning = true)
        },
        dismissButton = { DialogAction("取消", { confirming = false }) },
    )
}
