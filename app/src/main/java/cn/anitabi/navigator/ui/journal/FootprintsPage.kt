package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.ui.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun FootprintsPage(book: Book, journal: Journal) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val discovery by book.app.discoveryRepository.state.collectAsStateWithLifecycle()
    val areas by book.app.placeGuide.areas.collectAsStateWithLifecycle()
    val index = discovery.snapshot
    val localAreas = areas
    val summary by produceState<Footprints?>(null, journal.visits, index, localAreas) {
        value = withContext(Dispatchers.Default) {
            journal.visits.footprints(index) { localAreas?.city(it) }
        }
    }
    val stats = summary
    if (stats == null) {
        Notice("正在整理足迹…")
        return
    }
    BookList {
        item {
            Segmented(listOf("作品", "地区", "地点"), mode, { mode = it },
                optionTag = { "journal_footprints_$it" })
        }
        when (mode) {
            0 -> {
                item {
                    SectionTitle("作品收集进度")
                    if (stats.works.isEmpty()) EmptyNote("还没有关联作品的巡礼记录。")
                    else Notice("每个镜头只算一次。标为待补拍后，已拍进度依然保留。")
                }
                stats.works.forEach { work ->
                    item(key = work.work) { WorkCard(book, work) }
                    if (work.archived.isNotEmpty()) {
                        item { Notice("已不在当前目录 · ${work.archived.size} 个镜头") }
                        items(work.archived, key = { it.id }) { EntryRow(book, it) }
                    }
                }
            }
            1 -> {
                item {
                    SectionTitle("地区印章 · ${stats.regions.keys.count { it != null }}")
                    if (stats.regions.isEmpty()) EmptyNote("到访地点后，这里会按机位所在市区显示印章。")
                    else Notice("按机位坐标所在的市区归类。")
                }
                stats.regions.forEach { (region, sites) ->
                    item(key = "region-$region") {
                        PlaceGroup(book, sites, region ?: "地区待确认", "${sites.size} 个机位", region != null)
                    }
                }
            }
            else -> {
                item {
                    SectionTitle("到访地点 · ${stats.venues.size}")
                    if (stats.venues.isEmpty()) EmptyNote("还没有到访地点。")
                }
                items(stats.venues, key = { "place-${it.first().id}" }) { sites ->
                    val label = localAreas?.city(sites.first().point.coordinate)
                    val detail = listOfNotNull(label, if (sites.first().personal) "自选地点" else "${sites.size} 个镜头")
                    PlaceGroup(book, sites, sites.first().name, detail.joinToString(" · "), false)
                }
            }
        }
    }
}

@Composable
private fun WorkCard(book: Book, work: WorkProgress) {
    val c = LocalAppColors.current
    val fraction = work.total?.let { work.collected.toFloat() / it }
    Column(Modifier.fillMaxWidth().padding(vertical = Space.s).clip(Shapes.card).background(c.surfaceMuted)
        .testTag("journal_progress_${work.work}").clickable { book.open(Page.History(work.work)) }
        .padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(work.title, style = MaterialTheme.typography.titleMedium, color = c.ink)
        if (fraction != null) {
            Text("已拍 ${work.collected}/${work.total} · ${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.bodyLarge, color = c.ink)
            InkProgress(fraction = fraction, height = 6.dp)
        } else {
            Text("已拍 ${work.collected} · 总数暂不可用", style = MaterialTheme.typography.bodyLarge, color = c.ink)
        }
        Text("到访 ${work.reached} · 待补拍 ${work.pending} · 查看记录",
            style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
    }
}

@Composable
private fun PlaceGroup(book: Book, sites: List<Scene>, title: String, detail: String, stamp: Boolean) {
    val c = LocalAppColors.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val settled = hasSettledOn(expanded)
    ListRow(title, {
        if (sites.size == 1) book.open(Page.View(sites.single())) else if (settled) expanded = !expanded
    }, subtitle = if (sites.size == 1) detail else "$detail · " + if (expanded) "收起" else "展开",
        leading = if (stamp) {
            {
                Box(Modifier.size(44.dp).border(2.dp, c.ink, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Place, contentDescription = null, tint = c.ink)
                }
            }
        } else null)
    if (expanded && sites.size > 1) RowGroup {
        sites.forEach { site -> SceneRow(site, { book.open(Page.View(site)) }) }
    }
}
