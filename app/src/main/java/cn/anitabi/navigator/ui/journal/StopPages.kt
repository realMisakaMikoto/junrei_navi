package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.GeoPoint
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
    var location by rememberSaveable { mutableStateOf(old?.point?.coordinate?.numbers().orEmpty()) }
    var hidden by rememberSaveable { mutableStateOf(page.role != Placement.STATION) }
    val chosen = book.pages.pin
    LaunchedEffect(chosen) { if (chosen != null) location = chosen.numbers() }
    val coordinate = remember(location) { coordinates(location) }
    BookList {
        item {
            PaperField("地点名称", name, { name = it }, if (page.role == Placement.STATION) "例如 桑名站" else "例如 今晚的旅馆")
            PaperField("纬度、经度", location, { location = it }, "35.065, 136.691")
            ButtonRow {
                TextAction("在地图上选", book::pickOnMap)
                TextAction("用我的位置", { book.here?.let { location = it.numbers() } }, enabled = book.here != null)
            }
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
    val dateButtonReady = hasSettledOn(changingDate)
    fun confirm(move: Int = 0, skip: Boolean = false, other: String? = null) {
        if (dayIsGuided(day.id) || other != null && dayIsGuided(other)) {
            book.pages.message = "正在导航，请在导航中调整这一天"
            return
        }
        book.commit({ current ->
            val latest = current.journey(day.id) ?: return@commit current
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
                guiding -> "正在导航"
                exists -> "已有这个地点"
                else -> "移到当天末尾"
            }, enabled = !exists && !guiding && time != null)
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
                TextAction("当天跳过，保留记录", { confirm(skip = true) }, Modifier.fillMaxWidth())
            }
        }
    }
}
