package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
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
        TextAction("镜头详情", { book.open(Page.View(scene)) }, Modifier.testTag("scene_open"))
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
internal fun PlansPage(book: Book, journal: Journal) {
    val selected by book.search.state.collectAsStateWithLifecycle()
    val selection = remember(selected.selectedPointIds, selected.selectedAnimeData) { book.selected() }
    val minute = rememberNow().epochSecond / 60
    val today = remember(journal.journeys, minute) { journal.today(java.time.Instant.ofEpochSecond(minute * 60)) }
    var saved by remember { mutableStateOf<List<SavedTour>>(emptyList()) }
    LaunchedEffect(book) { saved = runCatching { book.app.tourRepository.getSavedTours() }.getOrDefault(emptyList()) }
    BookList {
        if (selection.isNotEmpty()) item {
            ListRow("选点草稿", { book.open(Page.Add(selection, fromDraft = true)) },
                Modifier.testTag("journal_draft"), subtitle = "${selection.size} 个镜头 · 选择行程和日期")
        }
        if (today.isNotEmpty()) item { SectionTitle("今天的安排") }
        items(today, key = { "today-" + it.day.id }) { (trip, day, number) ->
            ListRow("${trip.title} · 第 $number 天", { book.open(Page.Day(day.id)) },
                subtitle = "${day.startsAt} 出发 · ${day.progress}" +
                    if (trip.pending.isEmpty()) "" else " · ${trip.pending.size} 个待安排")
        }
        item {
            SectionTitle("按天计划")
            ListRow("智能推荐", { book.suggestOuting() }, Modifier.testTag("journal_suggest"), subtitle = "先看本机估算，再决定是否采用")
            if (selection.isEmpty()) {
                InkButton("新建行程", { book.open(Page.NewTrip(emptyList())) }, Modifier.fillMaxWidth())
            } else {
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
                    if (page.browsing && journal.favorites.isNotEmpty()) {
                        ListRow("多选加入行程", { book.open(Page.Favorites()) }, Modifier.testTag("favorites_select"))
                    }
                    PaperField("搜索收藏", query, { query = it }, "作品、城市、地点或话数")
                    ButtonRow {
                        TextAction(if (cities) "按作品分组" else "按城市分组", { if (filtersReady) cities = !cities })
                        TextAction(if (wish) "显示全部" else "只看想去", { if (filtersReady) wish = !wish })
                    }
                }
                if (groups.isEmpty()) item {
                    if (journal.favorites.isEmpty() && !onHome) Notice("还没有收藏的地点，可以从首页手账添加")
                    else if (journal.favorites.isEmpty()) NoticeAction("还没有收藏的地点", "去地图选地点", {
                        if (page.browsing) book.back() else {
                            book.back()
                            book.open(Page.Pick(page.dayId, page.recording))
                        }
                    }) else NoticeAction("没有匹配的收藏", "显示全部", { query = ""; wish = false })
                }
                groups.forEach { (name, group) ->
                    item {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            SectionTitle("$name · ${group.size}", Modifier.weight(1f))
                            val members = group.map { it.scene.id }.filterNot { it in existing }
                            val all = ids.containsAll(members)
                            if (!page.recording && !page.browsing && members.isNotEmpty()) TextAction(if (all) "取消全选" else "全选",
                                { if (selectionReady) page.ids = if (all) ids - members.toSet() else (ids + members).distinct() })
                        }
                    }
                    items(group, key = { it.scene.id }) { chosen ->
                        val site = chosen.scene
                        SceneRow(site, { book.open(Page.View(site, page.dayId)) },
                            listOfNotNull(labelOf(site), "想去".takeIf { chosen.wish }).joinToString(" · "), trailing = if (page.recording || page.browsing) null else ({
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
