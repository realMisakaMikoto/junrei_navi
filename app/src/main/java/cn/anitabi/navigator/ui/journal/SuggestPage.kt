package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.estimateDay
import cn.anitabi.navigator.core.model.mapProvider
import cn.anitabi.navigator.core.region.localZone
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.places.placeKey
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.home.LocateHelp
import cn.anitabi.navigator.ui.home.LocateHelpPrompt
import cn.anitabi.navigator.ui.home.rememberLocateAction
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.navigation.rememberNow
import cn.anitabi.navigator.ui.planner.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Book.zoneFor(point: GeoPoint?) =
    point?.let { app.territoryClassifier.classify(it)?.localZone() } ?: ZoneId.systemDefault()

internal fun Book.suggestOuting(day: JournalDay? = null, work: Long? = null, origin: Scene? = null) {
    val seeds = if (day == null) collectedSites().filterNot { it.personal } else emptyList()
    // A missing start means the user's current position, just as in JournalDay.draft.
    // The camera and the places one wants to visit do not decide where the trip begins.
    val zone = zoneFor(origin?.point?.coordinate ?: here)
    val now = java.time.ZonedDateTime.now(zone)
    val departure = maxOf(LocalTime.of(9, 0), now.toLocalTime().withSecond(0).withNano(0))
    val base = day ?: JournalDay(now.toLocalDate().toString(), startsAt = departure.toString(), zone = zone.id,
        start = origin, stops = seeds.filterNot { it.id == origin?.id }.map { DayStop(it, required = false) })
    open(Page.Suggest(day, OutingRequest(base, works = setOfNotNull(work), fromDraft = seeds.isNotEmpty())))
}

@Composable
internal fun SuggestPage(book: Book, journal: Journal, page: Page.Suggest) {
    val ui by book.discovery.state.collectAsStateWithLifecycle()
    val preview = page.preview
    if (preview != null) {
        OutingPreview(book, page, preview)
        return
    }
    val request = page.request
    val day = request.day
    val here = ui.location.takeUnless { ui.isLocationStale }
    val base = day.start?.point?.coordinate ?: here
    var locateHelp by remember { mutableStateOf<LocateHelp?>(null) }
    val areas by book.app.placeGuide.areas.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf<Placement?>(null) }
    var available by rememberSaveable { mutableStateOf(request.available.toString()) }
    var minutes by rememberSaveable { mutableStateOf(request.minutes.toString()) }
    var name by rememberSaveable { mutableStateOf("") }
    val startingPlaces = remember(journal.favorites, journal.visits) {
        val retakes = journal.visits.retakeIds()
        val candidates = journal.visits.filter { !it.shared && it.scene.id in retakes }.map { it.scene } +
            journal.favorites.sortedByDescending { it.wish }.map { it.scene }
        venueScenes(candidates.distinctBy { it.id }).map { it.first() }
    }
    val now = rememberNow()
    val valid = base != null && available.toIntOrNull() in 1..1440 && minutes.toIntOrNull() in 1..999 &&
        !day.isPast(now) && !day.returnElapsed(now)
    fun update(value: OutingRequest) {
        page.request = value
        page.feedback = null
    }
    fun edit(change: JournalDay.() -> JournalDay) = update(page.request.copy(day = page.request.day.change()))
    val context = LocalContext.current
    LaunchedEffect(page) {
        if (day.start == null && here == null && AndroidLocationProvider.hasLocationPermission(context)) {
            book.discovery.locate(initial = true)
        }
    }
    val liveZone = if (page.original == null && day.start == null && here != null) book.zoneFor(here) else null
    LaunchedEffect(liveZone) {
        if (liveZone != null && day.zone != liveZone.id && page.request.day.start == null) {
            edit { copy(zone = liveZone.id, date = maxOf(LocalDate.parse(date), LocalDate.now(liveZone)).toString()) }
        }
    }
    fun startAt(site: Scene) {
        val zone = if (page.original == null) book.zoneFor(site.point.coordinate) else ZoneId.of(day.zone)
        edit { copy(start = site, zone = zone.id, date = maxOf(LocalDate.parse(date), LocalDate.now(zone)).toString()) }
    }
    fun locate() {
        edit { copy(start = null) }
        book.discovery.locate()
    }
    val useCurrent = rememberLocateAction({ locateHelp = it }) { locate() }
    locateHelp?.let { help ->
        LocateHelpPrompt(help, onSolved = { locateHelp = null; locate() }, onDismiss = { locateHelp = null })
    }
    choosing?.let { role ->
        OriginChooser(book, base ?: day.next.firstOrNull()?.scene?.point?.coordinate,
            station = role == Placement.STATION, first = day.next.firstOrNull()?.scene, dismiss = { choosing = null }) { site ->
            if (role == Placement.STATION) edit { copy(station = site, returnBy = returnBy ?: "18:00") }
            else startAt(site)
            choosing = null
        }
    }
    val works = ui.data.snapshot?.subjects.orEmpty()
    val preferred = remember(works, request.works) { works.filter { it.id in request.works } }
    val found = remember(works, name) {
        val term = placeKey(name.trim())
        if (term.isBlank()) emptyList() else works.filter { subject ->
            listOfNotNull(subject.name, subject.anime.name, subject.englishName).any { term in placeKey(it) }
        }.take(8)
    }
    val inArea = remember(request.area, ui.areas) {
        val term = placeKey(request.area)
        if (term.isBlank()) emptyList() else ui.areas?.cities.orEmpty().filter { term in placeKey(it.name) }.take(4)
    }
    fun generate() {
        if (!valid || page.busy) return
        val instant = Instant.now()
        if (day.returnElapsed(instant) || day.isPast(instant)) {
            page.feedback = "日期或最晚回站时间已过，请重新设置。"
            return
        }
        val settings = request.copy(day = day.startingNoEarlierThan(instant), available = available.toInt(), minutes = minutes.toInt())
        val ask = settings.forEstimate(book.here) ?: return
        page.request = settings
        page.busy = true
        page.feedback = null
        book.pages.work.launch {
            try {
                val suggestion = withContext(Dispatchers.Default) {
                    val classify = book.app.territoryClassifier::classify
                    val region = classify(requireNotNull(ask.day.start).point.coordinate)
                    suggest(ask, journal, ui.data.snapshot, ui.areas?.byId.orEmpty(), { point ->
                        val other = classify(point)
                        if (day.mode == TravelMode.TRANSIT) region == other else region?.mapProvider == other?.mapProvider
                    }) { coroutineContext.ensureActive() }
                }
                if (page.request == settings) page.preview = suggestion
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                page.feedback = "暂时无法推荐，请核对出发地和可用时间。"
            } finally {
                page.busy = false
            }
        }
    }
    PlanningForm(footer = {
        PlanButton(if (page.busy) "正在挑选…" else "预览推荐", { generate() },
            Modifier.fillMaxWidth().testTag("suggest_preview"), enabled = valid && !page.busy,
            icon = Icons.Rounded.AutoAwesome)
    }) {
        item {
            Notice("先预览，确认后再保存。出发地不会分享给同行。")
            if (request.fromDraft) Notice("优先从草稿的 ${day.next.size} 个镜头中按时间挑选。草稿会保留，可在下方标记必去。")
            val address = base?.let { listOfNotNull(areas?.label(it) ?: it.numbers(), day.zone).joinToString(" · ") }
            val origin = day.start?.name ?: if (base == null && !ui.locating) "手选起点" else PlannerCopy.START_CURRENT
            PlanLink(origin, address ?: "搜索地点、地址或地图落针",
                Icons.Rounded.Place, { choosing = Placement.START }, Modifier.testTag("suggest_start"), featured = true)
            if (base == null) Notice(if (ui.locating) "正在定位…" else "未获取到位置，可手选起点或重新定位。")
            if (day.start != null || base == null) {
                TextAction(if (day.start != null) "改用当前位置" else "重新定位", useCurrent,
                    Modifier.testTag("suggest_use_current").padding(vertical = Space.xxs),
                    enabled = !page.busy && !ui.locating, icon = Icons.Rounded.MyLocation)
            }
            val alternatives = startingPlaces.filterNot { it.point.coordinate == day.start?.point?.coordinate }
            if (alternatives.size == 1) {
                val site = alternatives.single()
                TextAction("从${site.name}出发", { startAt(personalPlace(site.name, site.point.coordinate)) },
                    Modifier.fillMaxWidth().testTag("suggest_from_${site.id}"), icon = Icons.Rounded.Place)
            } else if (alternatives.isNotEmpty()) {
                ChipRow {
                    alternatives.take(12).forEach { site ->
                        PlainChip("从${site.name}出发", { startAt(personalPlace(site.name, site.point.coordinate)) },
                            Modifier.testTag("suggest_from_${site.id}"))
                    }
                }
            }
            if (page.original == null) {
                PlanningPair(
                    { DateRow("日期", day.date, ZoneId.of(day.zone)) { edit { copy(date = it) } } },
                    { TimeRow("出发时间", day.startsAt) { edit { copy(startsAt = it) } } },
                )
            } else TimeRow("出发时间", day.startsAt) { edit { copy(startsAt = it) } }
            if (day.isPast(Instant.now())) Notice("请先选择今天或以后的日期。", warning = true)
            if (day.returnElapsed(now)) Notice("最晚回站时间已过，请调整或取消返程限制。", warning = true)
            else if (day.startingNoEarlierThan(now) != day)
                Notice("原定出发时间已过，按现在出发重新估算。", warning = true)
            SectionTitle("行程时长")
            val presets = listOf("120", "240", "480")
            PlanChoices(listOf("两小时", "半天", "一天"), presets.indexOf(available)) { available = presets[it] }
            PlanningPair(
                { PaperField("总时长（含返程）", available, { available = it }, "1 至 1440", numbers = true, limit = 4, unit = "分钟") },
                { PaperField("每个新地点停留", minutes, { minutes = it }, "1 至 999", numbers = true, limit = 3, unit = "分钟") },
            )
            if (available.toIntOrNull() !in 1..1440 || minutes.toIntOrNull() !in 1..999)
                Notice("可用时间为 1 至 1440 分，每站停留 1 至 999 分。", warning = true)
            SectionTitle("交通与返程")
            val modes = listOf(TravelMode.WALK, TravelMode.TRANSIT)
            PlanChoices(listOf("步行", "公共交通"), modes.indexOf(day.mode)) { edit { copy(mode = modes[it]) } }
            if (day.mode !in modes)
                Notice("当前保留当天的${if (day.mode == TravelMode.BIKE) "骑行" else "驾车"}方式，可切换。")
            PlanLink(day.station?.name ?: "设置返程", if (day.station == null) "选择车站和最晚回站时间（可选）" else "更换返程车站",
                Icons.Rounded.Train, { choosing = Placement.STATION }, featured = true)
            if (day.station != null) {
                TimeRow("最晚回站", day.returnBy ?: "18:00") { edit { copy(returnBy = it) } }
                if (day.returnBy != null && day.returnBy < day.startsAt) Notice("按次日回站计算")
                TextAction("取消返程", { edit { copy(station = null, returnBy = null) } })
            }
            SectionTitle("挑选偏好")
            PaperField("偏好片区或场所（可选）", request.area, { update(request.copy(area = it)) }, "例如 世田谷、下北泽")
            inArea.forEach { city ->
                val focus = city.pointIds.firstNotNullOfOrNull { ui.pointsById[it]?.coordinate }
                if (focus != null) ListRow(city.name, {
                    update(request.copy(area = city.name))
                    startAt(personalPlace(city.name + "机位附近", focus))
                }, subtitle = "从片区内的机位出发 · ${city.pointIds.size} 个镜头")
            }
            PaperField("偏好作品（可多选）", name, { name = it }, "搜中文、日文或英文名")
            if (preferred.isEmpty() && name.isBlank()) Notice("不限作品，优先考虑收藏、补拍和顺路的地点")
            (preferred + found).distinctBy { it.id }.forEach { work ->
                val on = work.id in request.works
                ListRow(if (on) "✓ ${work.name}" else work.name, {
                    update(request.copy(works = if (on) request.works - work.id else request.works + work.id))
                    name = ""
                }, subtitle = if (on) "点按取消偏好" else "点按选中 · ${work.pointIds.size} 个镜头")
            }
            if (name.isNotBlank() && found.isEmpty()) Notice("没有找到作品。也可以只填片区或使用收藏。")
            if (preferred.isNotEmpty()) {
                val center = preferred.first().center ?: preferred.first().pointIds.firstNotNullOfOrNull { ui.pointsById[it]?.coordinate }
                if (center != null) TextAction("从作品所在片区出发", { startAt(personalPlace("作品所在片区", center)) })
            }
            PlanChoices(Interest.entries.map { it.label }, request.interest.ordinal) {
                update(request.copy(interest = Interest.entries[it]))
            }
            SwitchRow("同地连续镜头共用一次停留", day.shareVenueTime, { edit { copy(shareVenueTime = it) } })
            if (day.next.isNotEmpty()) {
                SwitchRow("在已选机位之外补充推荐", request.includeMore, { update(request.copy(includeMore = it)) })
                if (request.fromDraft) {
                    SectionTitle("选点草稿 · ${day.next.size} 个")
                    val allRequired = day.next.all { it.required }
                    SwitchRow("全部标为必去", allRequired, { required ->
                        edit { copy(stops = stops.map { it.copy(required = required) }) }
                    })
                } else SectionTitle("保留的安排 · ${day.next.size} 个")
                Notice("必去机位不会因时间不足被自动移除。可以点按切换为可选。")
            }
        }
        items(day.next, key = { "chosen-" + it.id }) { stop ->
            val duration = if (request.fromDraft) minutes.toIntOrNull() ?: request.minutes else stop.minutes
            SceneRow(stop.scene, { book.open(Page.View(stop.scene, page.original?.id)) }, "$duration 分", trailing = {
                TextAction(if (stop.required) "必去" else "可选", {
                    edit { copy(stops = stops.map { if (it.id == stop.id) it.copy(required = !it.required) else it }) }
                })
            })
        }
        item {
            if (ui.data.snapshot?.detailsCurrent != true) Notice("部分机位资料未齐，先使用已有资料和个人收藏。")
            if (base == null) Notice("等待定位，或手动选择出发地后再生成推荐。")
            page.feedback?.let { Notice(it, warning = true) }
        }
    }
}

private suspend fun Book.verify(day: JournalDay): cn.anitabi.navigator.core.model.TourPlan {
    val origin = day.start?.point?.coordinate ?: app.locationProvider.currentLocation()
    val state = day.draft("推荐预览").toUiState(null)
    val anime = requireNotNull(state.anime)
    val planner = app.tourPlanner
    return if (state.mode == TravelMode.TRANSIT) {
        val provider = planner.routeProvider(state.mode, origin, state.selectedPoints)
        planner.planTransit(state.copy(transitProvider = provider).transitRequest(anime, origin, Clock.systemUTC())) { _, _ -> }
    } else planner.planRoad(state.roadRequest(anime, origin))
}

internal fun outingEnd(date: String, time: LocalTime, zone: String, minutes: Int): String {
    val start = LocalDate.parse(date)
    return start.atTime(time).atZone(ZoneId.of(zone)).plusMinutes(minutes.toLong()).clockFrom(start)
}

@Composable
private fun OutingPreview(book: Book, page: Page.Suggest, preview: Suggestion) {
    val checked = page.checked
    val now = rememberNow()
    val request = preview.request
    val updated = request.day.startingNoEarlierThan(now)
    val current = remember(preview, updated) { preview.copy(request = request.copy(day = updated)) }
    val day = remember(current) { current.day }
    val actualDay = day.copy(start = page.request.day.start)
    val estimate = checked?.estimateDay(now)
    val balance = if (estimate?.reliable == true) minOf(
        request.available * 60L - estimate.seconds, estimate.marginSeconds ?: Long.MAX_VALUE
    ) else current.remaining * 60L
    val time = LocalTime.parse(day.startsAt)
    val expired = day.isPast(now) || day.returnElapsed(now)
    val saving = book.pages.saving === page
    val canApply = preview.chosen.isNotEmpty() && !page.busy && !expired && !saving
    fun replace(next: Suggestion?) {
        if (page.busy || saving) return
        page.checked = null
        page.feedback = null
        page.preview = next
    }
    fun verify() {
        if (!canApply || day.returnElapsed(Instant.now()) || day.isPast(Instant.now())) return
        page.feedback = null
        page.busy = true
        book.pages.work.launch {
            try {
                val result = withContext(Dispatchers.IO) { book.verify(actualDay) }
                if (page.preview == preview) page.checked = result
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                page.feedback = plannerFailureMessage(failure, book.app.isOffline()) + " 推荐仍可在本机编辑。"
            } finally {
                page.busy = false
            }
        }
    }
    fun save() {
        if (!canApply || page.busy || book.pages.saving === page || book.active !== page || page.preview !== preview) return
        val original = page.original
        val name = preview.chosen.mapNotNull { it.stop.scene.workName }.distinct().singleOrNull()
            ?: preview.request.area.ifBlank { day.date }
        book.commit({ current ->
            val saving = Instant.now()
            require(!day.isPast(saving) && !day.returnElapsed(saving) && !dayIsGuided(day.id))
            if (original == null) current.save(Journey(name + "巡礼", listOf(actualDay))) else {
                require(current.day(day.id) == original)
                val ids = day.stops.mapTo(hashSetOf()) { it.scene.id }
                val trip = requireNotNull(current.journey(day.id))
                current.save(trip.edit(day.id) { actualDay }.copy(pending = trip.pending.filterNot { it.id in ids }))
            }
        }) {
            book.back()
            if (book.active !is Page.Day) book.open(Page.Day(day.id))
        }
    }
    val list = rememberLazyListState()
    val order = rememberPreviewOrder(preview, list, !page.busy && !saving,
        movableIds = { plan -> plan.chosen.map { it.stop.id } },
        move = { plan, from, to -> plan.move(from, to - from) }, apply = { replace(it) })
    val placeCount = venueScenes(day.next.map { it.scene }).size
    val ready = hasSettledOn(preview, comesWithPage = true)
    PlanningForm(list = list, footer = {
        if (preview.chosen.isNotEmpty()) {
            val reason = when {
                expired -> "日期或最晚回站时间已过，请修改偏好"
                balance < 0 -> "预计超时 ${abs(balance).minutesText()}，可减少停留或移出地点"
                else -> "预计剩余 ${balance.spareTimeText()}"
            }
            Text(reason, style = MaterialTheme.typography.bodyMedium,
                color = if (expired || balance < 0) LocalAppColors.current.warning else LocalAppColors.current.inkMuted,
                modifier = Modifier.padding(bottom = Space.xs).testTag("suggest_balance"))
            val action = if (page.original == null) "创建行程" else "更新当天安排"
            PlanButton(if (saving) "保存中…" else "$action · ${preview.chosen.size} 站", { if (ready) save() },
                Modifier.fillMaxWidth().testTag("suggest_apply"), enabled = canApply && ready)
        }
    }) {
        item {
            SectionTitle("$placeCount 个地点 · ${preview.chosen.size} 个机位")
            if (request.fromDraft) {
                val picks = request.day.next.mapTo(hashSetOf()) { it.id }
                val used = preview.chosen.count { it.stop.id in picks }
                Notice("选用草稿中的 $used / ${picks.size} 个镜头，原草稿会保留。")
            }
            if (expired) Notice("日期或最晚回站时间已过，请修改偏好。", warning = true)
            val leaves = estimate?.begins?.clockAt(day.zone) ?: time.toString()
            Notice("${day.date} $leaves 从 ${day.start?.name} 出发" + (day.station?.let { station ->
                day.returnBy?.let { " · $it 前到 ${station.name}" } ?: " · 返回 ${station.name}"
            } ?: ""))
            if (preview.chosen.isEmpty()) {
                Notice("起点附近没有符合条件的机位。试试从收藏或作品所在片区出发，也可以延长时间。")
            } else if (checked == null) {
                val end = outingEnd(day.date, time, day.zone, preview.total)
                Text("估计 ${CommonCopy.duration(preview.total)} · $end 结束",
                    style = MaterialTheme.typography.titleLarge, color = LocalAppColors.current.ink)
                Notice("路上约 ${preview.travel} 分 · 停留 ${day.dwell} 分。按直线距离加绕行量估算，公交含粗略接驳和候车，尚未核对路线、班次和开放时间。")
            } else {
                SectionTitle("路线服务核算")
                DayTotals(checked, prominent = true)
                if (checked.mode == TravelMode.TRANSIT && checked.transitTimeMode == cn.anitabi.navigator.core.model.TransitTimeMode.NOW)
                    Notice("原出发时间已过，按当前时间查询。")
            }
            if (checked != null && estimate?.reliable != true)
                Notice("路线服务缺少完整时刻或路段，余量仍按本机估算。", warning = true)
            if (preview.chosen.isNotEmpty()) {
                if (balance < 0 && preview.chosen.any { !it.stop.required }) {
                    TextAction(if (checked == null) "精简可选机位，保留必去" else "移出一处可选机位，重新估算", {
                        if (checked == null) replace(current.trim()) else replace(preview.remove(
                            preview.chosen.filterNot { it.stop.required }.minBy { it.score }))
                    })
                }
            }
            if (preview.unavailable > 0) Notice("已略过无法与起点使用同一路线服务的推荐。")
            page.feedback?.let { Notice(it, warning = true) }
            ButtonRow {
                OutlineButton("修改偏好", { replace(null) }, enabled = !page.busy && !saving)
                if (preview.chosen.isNotEmpty()) OutlineButton(if (page.busy) "核对中…" else "核对路线（可选）", { verify() },
                    Modifier.testTag("suggest_check"), enabled = canApply)
            }
            if (checked == null && preview.chosen.isNotEmpty())
                Notice("核对时才将路线坐标发给已配置的路线服务，可能使用查询额度。")
        }
        itemsIndexed(order.shown.chosen, key = { _, option -> option.stop.id }) { i, option ->
            val site = option.stop.scene
            PreviewStop(option.stop.id, order) {
                SceneRow(site, { book.open(Page.View(site)) }, option.reason + " · ${option.stop.minutes} 分", i + 1,
                    trailing = if (option.stop.required) null else ({
                        IconAction(Icons.Rounded.Close, "移出${site.name}", { replace(preview.remove(option)) })
                    }))
            }
        }
        if (preview.alternatives.isNotEmpty()) item { SectionTitle("其他候选 · 点按查看机位") }
        items(preview.alternatives, key = { "extra-" + it.stop.id }) { option ->
            SceneRow(option.stop.scene, { book.open(Page.View(option.stop.scene)) }, option.reason, trailing = {
                TextAction("加入", { replace(preview.add(option)) }, enabled = !page.busy && !saving)
            })
        }
    }
}
