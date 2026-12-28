package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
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
        TextAction("手帳与取景", { book.open(Page.View(scene)) }, Modifier.testTag("scene_open"))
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
    var saved by remember { mutableStateOf<List<SavedTour>>(emptyList()) }
    val downloads by book.app.offlineLibrary.checks.collectAsStateWithLifecycle()
    LaunchedEffect(book) { saved = runCatching { book.app.tourRepository.getSavedTours() }.getOrDefault(emptyList()) }
    BookList {
        item {
            RowGroup {
                ListRow("收藏和愿望清单", { book.open(Page.Favorites()) }, subtitle = "${journal.favorites.size} 个镜头 · ${journal.favorites.count { it.wish }} 个想去")
                val own = journal.visits.filterNot { it.shared }
                ListRow("巡礼记录", { book.open(Page.History()) },
                    subtitle = "${own.map { it.scene.id }.distinct().size} 个地点 · ${own.count { it.photo != null }} 张实拍")
                ListRow("离线地图与资料", { book.open(Page.Offline(selection)) },
                    subtitle = if (downloads.isEmpty()) "下载目的地街道和参考图" else "已准备 ${downloads.count { it.prepared }} / ${downloads.size} 份")
                ListRow("私人分享与备份", { book.open(Page.Files()) }, subtitle = "同行副本、足迹和换机恢复")
            }
        }
        item { SectionTitle("我的行程") }
        item {
            InkButton("新建多日行程", { book.open(Page.NewTrip(emptyList())) }, Modifier.fillMaxWidth())
            if (selection.isNotEmpty()) TextAction("用当前 ${selection.size} 个地点安排", { book.open(Page.Add(selection)) }, Modifier.fillMaxWidth())
        }
        items(journal.journeys, key = { it.id }) { trip ->
            ListRow(trip.title, { book.open(Page.Trip(trip.id)) }, subtitle = trip.summary())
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
                trailing = { TextAction("安排", { book.open(Page.NewTrip(book.resolve(plan))) }) })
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
internal fun FavoritesPage(book: Book, journal: Journal) {
    var query by rememberSaveable { mutableStateOf("") }
    var cities by rememberSaveable { mutableStateOf(false) }
    var wish by rememberSaveable { mutableStateOf(false) }
    var ids by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val filtersReady = hasSettledOn(cities to wish)
    val selectionReady = hasSettledOn(ids)
    val groups = remember(journal.favorites, query, wish, cities) {
        journal.favorites.filter { saved ->
            val site = saved.scene
            (!wish || saved.wish) && listOfNotNull(site.name, site.city, site.workName, site.episode, site.badge)
                .any { it.contains(query.trim(), ignoreCase = true) }
        }.groupBy { if (cities) it.scene.city ?: "未标城市" else it.scene.workName ?: "自选地点" }
    }
    val selected = ids.mapNotNull { id -> journal.favorites.find { it.scene.id == id }?.scene }
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    PaperField("搜索收藏", query, { query = it }, "作品、城市、地点或话数")
                    ButtonRow {
                        TextAction(if (cities) "按作品分组" else "按城市分组", { if (filtersReady) cities = !cities })
                        TextAction(if (wish) "显示全部" else "只看想去", { if (filtersReady) wish = !wish })
                    }
                }
                if (groups.isEmpty()) item {
                    Notice(if (journal.favorites.isEmpty()) "在地图点开机位，轻点「收藏想去」即可放进手帳。" else "没有匹配的收藏。")
                }
                groups.forEach { (name, group) ->
                    item {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            SectionTitle("$name · ${group.size}", Modifier.weight(1f))
                            val members = group.map { it.scene.id }
                            val all = ids.containsAll(members)
                            TextAction(if (all) "取消全选" else "全选", { if (selectionReady) ids = if (all) ids - members.toSet() else (ids + members).distinct() })
                        }
                    }
                    items(group, key = { it.scene.id }) { chosen ->
                        val site = chosen.scene
                        ListRow(site.name, { book.open(Page.View(site)) }, leading = { SceneThumbnail(site) },
                            subtitle = listOfNotNull(if (cities) site.workName else site.city, site.badge, "想去".takeIf { chosen.wish }).joinToString(" · "),
                            trailing = {
                                val on = site.id in ids
                                TextAction(if (on) "已选" else "选取", { if (selectionReady) ids = if (on) ids - site.id else ids + site.id })
                            })
                    }
                }
            }
        }
        if (selected.isNotEmpty()) InkButton("安排 ${selected.size} 个镜头", { book.open(Page.Add(selected)) },
            Modifier.fillMaxWidth().padding(vertical = Space.s))
    }
}
