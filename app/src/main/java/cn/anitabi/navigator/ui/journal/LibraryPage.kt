package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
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
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import cn.anitabi.navigator.ui.home.isKeyboardUp
import cn.anitabi.navigator.ui.navigation.rememberNow
import kotlinx.coroutines.launch

@Composable
internal fun FavoriteSceneAction(scene: Scene) {
    val book = LocalBook.current ?: return
    val journal by book.store.state.collectAsStateWithLifecycle()
    val saved = journal.favorites.any { it.scene.id == scene.id }
    val settled = hasSettledOn(saved)
    TextAction(if (saved) "已收藏" else "收藏想去", {
        if (settled) book.edit { it.favorite(scene, if (saved) null else true) }
    }, Modifier.testTag("scene_favorite"), icon = if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, checked = saved)
}

@Composable
internal fun TripActions() {
    val book = LocalBook.current ?: return
    // A separate row would push the first place and its remove button behind the planner footer.
    var open by remember { mutableStateOf(false) }
    Box {
        TextAction("更多操作", { open = true }, Modifier.testTag("trip_journal_menu"))
        InkMenu(expanded = open, onDismissRequest = { open = false }) {
            InkMenuItem("安排多日", { open = false; book.open(Page.Add(book.selected(), fromDraft = true)) })
            InkMenuItem("离线准备", { open = false; book.open(Page.Offline(book.selected())) })
        }
    }
}

@Composable
internal fun PlansPage(book: Book, journal: Journal) {
    val selection = book.draftSites(journal)
    val minute = rememberNow().epochSecond / 60
    val today = remember(journal.journeys, minute) { journal.today(java.time.Instant.ofEpochSecond(minute * 60)) }
    var saved by remember { mutableStateOf<List<SavedTour>>(emptyList()) }
    LaunchedEffect(book) { saved = runCatching { book.app.tourRepository.getSavedTours() }.getOrDefault(emptyList()) }
    BookList {
        item {
            val c = LocalAppColors.current
            val large = isLargeText()
            Column(Modifier.fillMaxWidth().clip(Shapes.card).background(c.surface).padding(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s)) {
                if (selection.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        Icon(Icons.Rounded.Bookmarks, null, Modifier.size(Size.icon), tint = c.ink)
                        Text("选点草稿", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    }
                    Text("先收集地点，创建行程后再按天多选。", style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
                } else {
                    val count = TripCopy.count(selection.size, selection.count { it.personal })
                    PlanLink(TripCopy.TITLE, if (large) count else "$count · 按天安排", Icons.Rounded.Bookmarks,
                        { book.open(Page.Add(selection, fromDraft = true)) }, Modifier.testTag("journal_draft"), featured = true)
                }
                ButtonRow {
                    TextAction("从地图选地点", { book.open(Page.Pick()) }, icon = Icons.Rounded.Map)
                    TextAction("从收藏选地点", { book.open(Page.Favorites()) }, icon = Icons.Rounded.FavoriteBorder)
                }
                PlanButton(if (selection.isEmpty()) "新建行程" else if (large) "用草稿创建" else "用草稿新建行程",
                    { book.open(Page.NewTrip(selection, fromDraft = selection.isNotEmpty())) },
                    Modifier.fillMaxWidth().testTag("plans_create"), icon = Icons.Rounded.Add)
                if (selection.isNotEmpty()) {
                    TextAction("新建空白行程", { book.open(Page.NewTrip(emptyList())) },
                        Modifier.fillMaxWidth(), icon = Icons.Rounded.CalendarToday)
                }
            }
            PlanLink("智能推荐", "选择出发地和时长", Icons.Rounded.AutoAwesome,
                { book.suggestOuting() }, Modifier.padding(top = Space.s).testTag("journal_suggest"), featured = true)
        }
        if (today.isNotEmpty()) item { SectionTitle("今天的安排") }
        items(today, key = { "today-" + it.day.id }) { (trip, day, number) ->
            PlanLink(trip.title, "第 $number 天 · ${day.startsAt} 出发\n${day.progress}" +
                if (trip.pending.isEmpty()) "" else " · ${trip.pending.size} 个待安排",
                Icons.Rounded.Today, { book.open(Page.Day(day.id)) },
                cover = day.stops.firstOrNull { !it.scene.point.imageUrl.isNullOrBlank() }?.scene)
        }
        if (journal.journeys.isNotEmpty()) item { SectionTitle("按天计划") }
        items(journal.journeys, key = { it.id }) { trip ->
            PlanLink(trip.title, trip.summary() + if (trip.pending.isEmpty()) "" else " · 草稿 ${trip.pending.size} 个",
                Icons.Rounded.DateRange, { book.open(Page.Trip(trip.id)) },
                cover = remember(trip) {
                    (trip.days.asSequence().flatMap { it.stops.asSequence().map(DayStop::scene) } + trip.pending)
                        .firstOrNull { !it.point.imageUrl.isNullOrBlank() }
                })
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
            Column(Modifier.padding(vertical = Space.xxs).clip(Shapes.row).background(LocalAppColors.current.surface)) {
                PlanLink(plan.schedule?.title ?: plan.anime.nameCn ?: plan.anime.name,
                    listOfNotNull(plan.schedule?.date, "${plan.selectedPoints.size} 个地点").joinToString(" · "),
                    Icons.Rounded.Route, { book.close(); book.openSaved(plan.id) })
                TextAction("用地点新建", { book.open(Page.NewTrip(book.resolve(plan))) },
                    Modifier.padding(horizontal = Space.m).padding(bottom = Space.m).fillMaxWidth(), icon = Icons.Rounded.Add)
            }
        }
    }
}

internal fun Journey.summary() = "${days.firstOrNull()?.date.orEmpty()} · ${days.size} 天 · ${days.sumOf { it.stops.size }} 个地点"
internal val Scene.badge get() = listOfNotNull(
    episode?.takeIf(String::isNotBlank)?.let { if (it.all(Char::isDigit)) "第 ${it} 话" else it },
    timecodeSeconds?.let { CommonCopy.timecode(it.toInt()) },
).joinToString("  ").takeIf(String::isNotEmpty)

@Composable
internal fun SceneThumbnail(scene: Scene, modifier: Modifier = Modifier) {
    DiscoveryImage(scene.point.imageUrl, AnitabiImageVariant.THUMBNAIL,
        modifier.size(80.dp, 54.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)),
        compact = true, background = LocalAppColors.current.surfaceStrong)
}

private val episodeTerm = Regex("""(?:EP\s*|第\s*)?(\d+)(?:\s*[话話集])?""", RegexOption.IGNORE_CASE)

private fun String.episodeIndex() = episodeTerm.matchEntire(trim())?.groupValues?.get(1)?.toIntOrNull()

internal fun Scene.matchesFavorite(term: String, location: String?): Boolean {
    val query = term.trim()
    if (query.isEmpty()) return true
    // Keep literal digits in titles and places. Only episode numbers lose their padding.
    if (listOfNotNull(name, workName, work?.name, location, city).any { it.contains(query, ignoreCase = true) }) return true
    val number = query.episodeIndex()
    return if (number != null) episode?.episodeIndex() == number
    else badge?.contains(query, ignoreCase = true) == true
}

@Composable
internal fun FavoritesPage(book: Book, journal: Journal, page: Page.Favorites, onHome: Boolean) {
    val day = page.dayId?.let(journal::day)
    val existing = remember(day) { day?.allSites.orEmpty().mapTo(hashSetOf()) { it.id } }
    var query by rememberSaveable { mutableStateOf("") }
    var cities by rememberSaveable { mutableStateOf(false) }
    var wish by rememberSaveable { mutableStateOf(false) }
    val ids = page.ids
    val filtersReady = hasSettledOn(cities to wish)
    val typing = isKeyboardUp()
    val areas by book.app.placeGuide.areas.collectAsStateWithLifecycle()
    fun labelOf(site: Scene) = areas?.label(site.point.coordinate)
    val discovery by book.discovery.state.collectAsStateWithLifecycle()
    val favorites = remember(journal.favorites, discovery.pointsById, discovery.data.snapshot?.subjects) {
        val works = discovery.data.snapshot?.subjects.orEmpty().associateBy { it.id }
        journal.favorites.map { saved ->
            val point = discovery.pointsById[saved.scene.id]
            if (point == null) saved else saved.copy(scene = saved.scene.withDetails(point, works[point.subjectId]))
        }
    }
    val taken = remember(journal.visits) { journal.visits.collectedIds() }
    val retakes = remember(journal.visits) { journal.visits.pendingRetakeIds() }
    val groups = remember(favorites, query, wish, cities, areas) {
        favorites.filter { saved ->
            (!wish || saved.wish) && saved.scene.matchesFavorite(query, labelOf(saved.scene))
        }.groupBy { if (cities) labelOf(it.scene) ?: "未标城市" else it.scene.workName ?: "自选地点" }
    }
    val selected = ids.filterNot { it in existing }.mapNotNull { id -> journal.favorites.find { it.scene.id == id }?.scene }
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    if (day != null) Notice("添加到 ${day.date}")
                    // Keep the first match above the keyboard, including its episode and wish status.
                    if (!typing && page.browsing && journal.favorites.isNotEmpty()) {
                        PlanButton("多选放入草稿", { book.open(Page.Favorites()) },
                            Modifier.fillMaxWidth().testTag("favorites_select"), icon = Icons.AutoMirrored.Rounded.PlaylistAdd)
                    }
                    PaperField("搜索收藏", query, { query = it }, "作品、城市、地点或话数")
                    if (!typing || cities || wish) ButtonRow {
                        TextAction(if (cities) "按作品分组" else "按城市分组", { if (filtersReady) cities = !cities }, icon = Icons.Rounded.LocationCity)
                        TextAction(if (wish) "显示全部" else "只看想去", { if (filtersReady) wish = !wish }, icon = Icons.Rounded.FavoriteBorder, checked = wish)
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
                            if (!page.recording && !page.browsing && members.isNotEmpty()) SelectAllAction(all) {
                                page.ids = if (all) ids - members.toSet() else (ids + members).distinct()
                            }
                        }
                    }
                    items(group, key = { it.scene.id }) { chosen ->
                        val site = chosen.scene
                        SceneRow(site, { book.open(Page.View(site, page.dayId)) },
                            listOfNotNull(
                                "想去".takeIf { chosen.wish }, "已拍".takeIf { site.id in taken },
                                "待补拍".takeIf { site.id in retakes }, labelOf(site),
                            ).joinToString(" · "), trailing = if (page.recording || page.browsing) null else ({
                                val on = site.id in ids
                                PickAction(on, { page.ids = if (on) ids - site.id else ids + site.id },
                                    Modifier.testTag("favorite_pick_${site.id}"), available = site.id !in existing)
                            }))
                    }
                }
            }
        }
        if (selected.isNotEmpty()) PlanButton(if (day == null) "放入草稿 · ${selected.size} 个地点" else "添加 ${selected.size} 个地点到 ${day.date}", {
            if (day == null) book.collectSites(selected) else book.addToDay(day.id, selected, book::back)
        }, Modifier.fillMaxWidth().padding(vertical = Space.s).testTag("favorites_done"), icon = Icons.AutoMirrored.Rounded.PlaylistAdd)
    }
}
