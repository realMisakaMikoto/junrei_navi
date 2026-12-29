package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import cn.anitabi.navigator.ui.navigation.rememberNow
import kotlinx.coroutines.launch

@Composable
internal fun SceneActions(scene: Scene, modifier: Modifier = Modifier) {
    val book = LocalBook.current ?: return
    val journal by book.store.state.collectAsStateWithLifecycle()
    val saved = journal.favorites.any { it.scene.id == scene.id }
    val settled = hasSettledOn(saved)
    ButtonRow(modifier) {
        TextAction(if (saved) "已收藏" else "收藏想去", {
            if (settled) book.edit { it.favorite(scene, if (saved) null else true) }
        }, Modifier.testTag("scene_favorite"))
        TextAction("拍照与记录", { book.open(Page.View(scene)) }, Modifier.testTag("scene_open"))
    }
}

@Composable
internal fun TripActions() {
    val book = LocalBook.current ?: return
    // A separate row would push the first place and its remove button behind the planner footer.
    var open by remember { mutableStateOf(false) }
    Box {
        TextAction("手帳", { open = true }, Modifier.testTag("trip_journal_menu"))
        InkMenu(expanded = open, onDismissRequest = { open = false }) {
            InkMenuItem("安排多日", { open = false; book.open(Page.Add(book.selected())) })
            InkMenuItem("离线准备", { open = false; book.open(Page.Offline(book.selected())) })
        }
    }
}

@Composable
internal fun LibraryPage(book: Book, journal: Journal) {
    val selection = remember { book.selected() }
    val downloads by book.app.offlineLibrary.checks.collectAsStateWithLifecycle()
    val minute = rememberNow().epochSecond / 60
    val today = remember(journal.journeys, minute) { journal.today(java.time.Instant.ofEpochSecond(minute * 60)) }
    val own = remember(journal.visits) { journal.visits.filterNot { it.shared } }
    val retakes = remember(own) { own.retakeIds().size }
    BookList {
        if (today.isNotEmpty()) item {
            val one = today.singleOrNull()
            if (one != null) {
                SectionTitle("今天 · ${one.trip.title} · 第 ${one.number} 天")
                val next = one.day.next.firstOrNull()?.scene?.name
                Text(next?.let { "下一站 · $it" } ?: if (one.day.stops.isEmpty()) "今天还没有安排地点" else "今天没有待访地点",
                    style = MaterialTheme.typography.titleLarge, color = LocalAppColors.current.ink)
                Notice(one.day.progress)
            } else {
                SectionTitle("今天有 ${today.size} 份安排")
            }
            InkButton("查看今天的安排", {
                book.open(if (one != null) Page.Day(one.day.id) else Page.Plans())
            }, Modifier.fillMaxWidth())
        } else if (selection.isNotEmpty()) item {
            Notice("地图已选 ${selection.size} 个地点，可以分配到不同日期")
            InkButton("安排选中的 ${selection.size} 个地点", { book.open(Page.Add(selection)) }, Modifier.fillMaxWidth())
        } else if (journal.journeys.isEmpty() && journal.favorites.isEmpty() && own.isEmpty()) item {
            Notice("先选一个地点，可以安排行程或直接记录到访")
            InkButton("去地图选地点", { book.open(Page.Pick()) }, Modifier.fillMaxWidth())
        }
        item {
            Spacer(Modifier.height(Space.l))
            val c = LocalAppColors.current
            val arrow: @Composable () -> Unit = {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.inkMuted)
            }
            RowGroup {
                ListRow("安排行程", { book.open(Page.Plans()) }, Modifier.testTag("journal_plans"),
                    subtitle = if (journal.journeys.isEmpty()) "从地图或收藏选地点，按天安排" else "${journal.journeys.size} 个行程 · 查看与改期",
                    leading = { Icon(Icons.Rounded.DateRange, null, tint = c.ink) }, trailing = arrow)
                ListRow("智能推荐", { book.suggestOuting() }, Modifier.testTag("journal_suggest"),
                    subtitle = "从车站或住宿出发，按时间挑选机位", trailing = arrow)
                ListRow("拍照或记一笔", { book.open(Page.Record()) }, Modifier.testTag("journal_record"),
                    subtitle = if (today.isEmpty()) "不用建行程也能记录" else "从今天的地点或地图中选择",
                    leading = { Icon(Icons.Rounded.Edit, null, tint = c.ink) }, trailing = arrow)
                ListRow("回看记录", { book.open(Page.History()) }, Modifier.testTag("journal_history"),
                    subtitle = when {
                        retakes > 0 -> "${own.size} 条个人记录 · $retakes 个待补拍"
                        own.isNotEmpty() -> "${own.size} 条个人记录 · ${own.count { it.photo != null }} 张实拍"
                        else -> "照片、笔记和待补拍地点"
                    }, leading = { Icon(Icons.Rounded.History, null, tint = c.ink) }, trailing = arrow)
            }
            SectionTitle("收藏与资料")
            downloads.filter { it.prepared }.maxByOrNull { it.bundle.updated }?.let { last ->
                ListRow("打开已下载街区", { book.openBundle(last.bundle) }, subtitle = last.bundle.name)
            }
            RowGroup {
                ListRow("收藏的地点", { book.open(Page.Favorites()) },
                    subtitle = "${journal.favorites.size} 个镜头 · ${journal.favorites.count { it.wish }} 个想去")
                ListRow("离线地图与资料", { book.open(Page.Offline(selection)) },
                    subtitle = if (downloads.isEmpty()) "下载目的地街道和参考图" else "已准备 ${downloads.count { it.prepared }} / ${downloads.size} 份")
                ListRow("私人分享与备份", { book.open(Page.Files()) }, subtitle = "同行副本、足迹和换机恢复")
            }
        }
    }
}

@Composable
internal fun RecordPage(book: Book, journal: Journal) {
    val minute = rememberNow().epochSecond / 60
    val today = remember(journal.journeys, minute) { journal.today(java.time.Instant.ofEpochSecond(minute * 60)) }
    val selected = remember { book.selected() }
    BookList {
        item {
            Notice("选一个地点拍照、标记到访或写笔记")
            InkButton("从地图选地点", { book.open(Page.Pick(recording = true)) }, Modifier.fillMaxWidth())
            if (journal.favorites.isNotEmpty()) TextAction("从收藏选地点",
                { book.open(Page.Favorites(recording = true)) }, Modifier.fillMaxWidth())
        }
        today.filter { it.day.stops.isNotEmpty() }.forEach { (trip, day, number) ->
            item { SectionTitle("今天 · ${trip.title} · 第 $number 天") }
            items(day.stops, key = { "${day.id}-${it.id}" }) { stop ->
                SceneRow(stop.scene, { book.open(Page.View(stop.scene, day.id)) }, stop.statusLabel)
            }
        }
        if (selected.isNotEmpty()) item { SectionTitle("地图已选 · 单独记录") }
        items(selected, key = { it.id }) { site -> SceneRow(site, { book.open(Page.View(site)) }) }
    }
}

@Composable
internal fun PlansPage(book: Book, journal: Journal) {
    val selection = remember { book.selected() }
    val minute = rememberNow().epochSecond / 60
    val today = remember(journal.journeys, minute) { journal.today(java.time.Instant.ofEpochSecond(minute * 60)) }
    var saved by remember { mutableStateOf<List<SavedTour>>(emptyList()) }
    LaunchedEffect(book) { saved = runCatching { book.app.tourRepository.getSavedTours() }.getOrDefault(emptyList()) }
    BookList {
        if (today.isNotEmpty()) item { SectionTitle("今天的安排") }
        items(today, key = { "today-" + it.day.id }) { (trip, day, number) ->
            ListRow("${trip.title} · 第 $number 天", { book.open(Page.Day(day.id)) },
                subtitle = "${day.startsAt} 出发 · ${day.progress}" +
                    if (trip.pending.isEmpty()) "" else " · ${trip.pending.size} 个待安排")
        }
        item {
            SectionTitle("按天计划")
            ListRow("智能推荐", { book.suggestOuting() }, subtitle = "先看本机估算，再决定是否采用")
            if (selection.isEmpty()) {
                InkButton("新建行程", { book.open(Page.NewTrip(emptyList())) }, Modifier.fillMaxWidth())
            } else {
                InkButton("安排选中的 ${selection.size} 个地点", { book.open(Page.Add(selection)) }, Modifier.fillMaxWidth())
                TextAction("新建空白行程", { book.open(Page.NewTrip(emptyList())) }, Modifier.fillMaxWidth())
            }
            ButtonRow {
                TextAction("从地图选地点", { book.open(Page.Pick()) })
                TextAction("从收藏选地点", { book.open(Page.Favorites()) })
            }
        }
        items(journal.journeys, key = { it.id }) { trip ->
            ListRow(trip.title, { book.open(Page.Trip(trip.id)) }, subtitle = trip.summary() +
                if (trip.pending.isEmpty()) "" else " · ${trip.pending.size} 个待安排")
        }
        if (journal.recoveredDrafts.isNotEmpty()) item { SectionTitle("从备份恢复的草稿") }
        items(journal.recoveredDrafts, key = { "draft-" + it.draftId }) { draft ->
            ListRow(draft.schedule?.title ?: draft.displayAnime.name, {
                book.scope.launch { if (book.openPlanner(draft.copy(draftId = newId(), generatedTourId = null))) book.close() }
            }, subtitle = "${draft.selectedPoints.size} 个地点 · 打开草稿副本")
        }
        if (saved.isNotEmpty()) item { SectionTitle("已保存的路线") }
        items(saved, key = { "saved-" + it.plan.id }) { previous ->
            val plan = previous.plan
            ListRow(plan.schedule?.title ?: plan.anime.nameCn ?: plan.anime.name,
                { book.close(); book.openSaved(plan.id) },
                subtitle = listOfNotNull(plan.schedule?.date, "${plan.selectedPoints.size} 个地点").joinToString(" · "),
                trailing = { TextAction("用地点新建", { book.open(Page.NewTrip(book.resolve(plan))) }) })
        }
    }
}

internal fun Journey.summary() = "${days.firstOrNull()?.date.orEmpty()} · ${days.size} 天 · ${days.sumOf { it.stops.size }} 个地点"
internal val Scene.badge get() = listOfNotNull(
    episode?.takeIf(String::isNotBlank)?.let { if (it.all(Char::isDigit)) "第 ${it} 话" else it },
    timecodeSeconds?.let { CommonCopy.timecode(it.toInt()) },
).joinToString("  ").takeIf(String::isNotEmpty)

@Composable
internal fun SceneThumbnail(scene: Scene) {
    DiscoveryImage(scene.point.imageUrl, AnitabiImageVariant.THUMBNAIL,
        Modifier.size(72.dp, 48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(9.dp)), compact = true)
}

@Composable
internal fun FavoritesPage(book: Book, journal: Journal, page: Page.Favorites, onHome: Boolean) {
    val day = page.dayId?.let(journal::day)
    val existing = remember(day) { day?.stops.orEmpty().mapTo(hashSetOf()) { it.scene.id } }
    var query by rememberSaveable { mutableStateOf("") }
    var cities by rememberSaveable { mutableStateOf(false) }
    var wish by rememberSaveable { mutableStateOf(false) }
    val ids = page.ids
    val filtersReady = hasSettledOn(cities to wish)
    val selectionReady = hasSettledOn(ids)
    val areas by book.app.placeGuide.areas.collectAsStateWithLifecycle()
    fun labelOf(site: Scene) = areas?.label(site.point.coordinate)
    val groups = remember(journal.favorites, query, wish, cities, areas) {
        journal.favorites.filter { saved ->
            val site = saved.scene
            (!wish || saved.wish) && listOfNotNull(site.name, labelOf(site), site.workName, site.episode, site.badge)
                .any { it.contains(query.trim(), ignoreCase = true) }
        }.groupBy { if (cities) labelOf(it.scene) ?: "未标城市" else it.scene.workName ?: "自选地点" }
    }
    val selected = ids.filterNot { it in existing }.mapNotNull { id -> journal.favorites.find { it.scene.id == id }?.scene }
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    if (day != null) Notice("添加到 ${day.date}")
                    PaperField("搜索收藏", query, { query = it }, "作品、城市、地点或话数")
                    ButtonRow {
                        TextAction(if (cities) "按作品分组" else "按城市分组", { if (filtersReady) cities = !cities })
                        TextAction(if (wish) "显示全部" else "只看想去", { if (filtersReady) wish = !wish })
                    }
                }
                if (groups.isEmpty()) item {
                    if (journal.favorites.isEmpty() && !onHome) Notice("还没有收藏的地点，可以从首页手账添加")
                    else if (journal.favorites.isEmpty()) NoticeAction("还没有收藏的地点", "去地图选地点", {
                        book.back()
                        book.open(Page.Pick(page.dayId, page.recording))
                    }) else NoticeAction("没有匹配的收藏", "显示全部", { query = ""; wish = false })
                }
                groups.forEach { (name, group) ->
                    item {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            SectionTitle("$name · ${group.size}", Modifier.weight(1f))
                            val members = group.map { it.scene.id }.filterNot { it in existing }
                            val all = ids.containsAll(members)
                            if (!page.recording && members.isNotEmpty()) TextAction(if (all) "取消全选" else "全选",
                                { if (selectionReady) page.ids = if (all) ids - members.toSet() else (ids + members).distinct() })
                        }
                    }
                    items(group, key = { it.scene.id }) { chosen ->
                        val site = chosen.scene
                        SceneRow(site, { book.open(Page.View(site)) },
                            listOfNotNull(labelOf(site), "想去".takeIf { chosen.wish }).joinToString(" · "), trailing = if (page.recording) null else ({
                                val on = site.id in ids
                                if (site.id in existing) TextAction("已添加", {}, enabled = false)
                                else TextAction(if (on) "已选" else "选取", { if (selectionReady) page.ids = if (on) ids - site.id else ids + site.id })
                            }))
                    }
                }
            }
        }
        if (selected.isNotEmpty()) InkButton(if (day == null) "安排 ${selected.size} 个地点" else "添加 ${selected.size} 个地点到 ${day.date}", {
            if (day == null) book.open(Page.Add(selected)) else book.addToDay(day.id, selected, book::back)
        }, Modifier.fillMaxWidth().padding(vertical = Space.s))
    }
}
