package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.offline.*
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.*
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OfflinePage(book: Book, journal: Journal, page: Page.Offline) {
    val library = book.app.offlineLibrary
    val checks by library.checks.collectAsStateWithLifecycle()
    val active by library.activity.collectAsStateWithLifecycle()
    val issue by library.message.collectAsStateWithLifecycle()
    var options by rememberSaveable { mutableStateOf(0) }
    var size by rememberSaveable { mutableIntStateOf(1) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<BundleCheck?>(null) }
    val groups = remember(journal, page) {
        buildList {
            if (page.sites.isNotEmpty()) add(page.title to page.sites)
            journal.journeys.forEach { trip ->
                trip.days.filter { it.allSites.isNotEmpty() }.forEach { add("${trip.title} · ${it.date}" to it.allSites) }
            }
            if (journal.favorites.isNotEmpty()) add("想去的地点" to journal.favorites.filter { it.wish }.map { it.scene })
            add("仅保存当前街区" to emptyList<Scene>())
        }.distinct()
    }
    val (label, sites) = groups.getOrNull(options) ?: groups.first()
    val center = sites.find { it.id == selected } ?: sites.firstOrNull()
    val destination = center?.point?.coordinate ?: book.at ?: book.here
    val radius = listOf(500, 1_500, 3_000, 5_000)[size]
    val draft = remember(destination, radius, sites) {
        destination?.let { point -> runCatching { OfflineBundle(label, MapArea(point, radius), sites) }.getOrNull() }
    }
    val blocks = remember(draft) { draft?.area?.tiles()?.size ?: 0 }
    LaunchedEffect(library) { library.checkAgain() }
    val local = checks.filter { it.saved > 0 }.sortedByDescending { it.bundle.updated }
    BookList {
        if (local.isNotEmpty()) item {
            SectionTitle("已下载街区 · 离线可用")
            ChipRow {
                local.forEach { check ->
                    PlainChip(check.bundle.name, { book.openBundle(check.bundle) }, count = check.bundle.scenes.size)
                }
            }
            if (local.any { it.saved < it.total }) Notice("部分街区尚未下载完整，打开后可能缺少街道或字体。")
        }
        item {
            SectionTitle("准备范围")
            ChipRow {
                groups.forEachIndexed { i, group -> ToggleChip(group.first, options == i, { options = i; selected = null }) }
            }
            if (sites.isNotEmpty()) {
                Notice("以 ${center?.name} 为中心，点选其他地点可切换范围。")
                ChipRow {
                    sites.forEach { site -> ToggleChip(site.name, site.id == center?.id, { selected = site.id }) }
                }
            } else Notice("以当前地图中心为准，返回地图拖动后可重新选区。")
            Segmented(listOf("1 公里", "3 公里", "6 公里", "10 公里"), size, { size = it })
            if (draft != null) {
                Notice("边长 ${CommonCopy.distance(radius * 2.0)} 的街区 · $blocks 块地图 · ${sites.size} 个地点")
                val uncovered = draft.uncovered
                if (uncovered.isNotEmpty()) Notice(
                    "底图范围外 · ${uncovered.joinToString("、") { it.name }}。这些地点的资料也会保存，街道需另选范围。", warning = true)
                val estimate = (blocks * 90_000L + 490_000L).coerceAtMost(MAP_BYTE_LIMIT)
                Notice("底图估计 ${fileSizeText(estimate)}，单包最多 50 MB。参考图另计，下载后显示实际大小。")
            } else Notice("打开地图选好地点后再试。")
            if (active == null) {
                val existing = checks.firstOrNull { it.bundle.area == draft?.area && it.bundle.name == draft.name }
                InkButton(if (existing == null) "下载地图和资料" else "检查并补齐资料", {
                    if (draft != null) {
                        val next = if (existing == null) draft else existing.bundle.copy(
                            scenes = (draft.scenes + existing.bundle.scenes).distinctBy { it.id }, updated = System.currentTimeMillis())
                        expanded = next.id
                        library.start(next)
                    }
                }, Modifier.fillMaxWidth().testTag("offline_download"), enabled = draft != null && blocks in 1..MAP_TILE_LIMIT)
                issue?.let { Notice(it, warning = true) }
            }
            active?.let { task ->
                val count = if (task.total > 0) " · ${task.done} / ${task.total}" else ""
                Notice(task.label + count + if (task.bytes > 0) " · ${fileSizeText(task.bytes)}" else "")
                InkProgress(Modifier.fillMaxWidth(), fraction = task.total.takeIf { it > 0 }?.let { task.done.toFloat() / it })
                TextAction("暂停下载", library::cancel, Modifier.fillMaxWidth())
            }
            Notice("断网可看街道、机位和参考图。新路线、偏航重算和实时公交需要网络。")
            SectionTitle("手机上的资料 · ${checks.size} 份")
        }
        checks.forEach { check ->
            val bundle = check.bundle
            item(key = bundle.id) {
                val running = active?.takeIf { it.id == bundle.id }
                val ready = if (running != null) "下载中" else if (check.prepared) "就绪" else "检查缺项"
                val maps = running?.label ?: "街道与字体 ${check.saved}/${check.total}"
                ListRow(bundle.name, { expanded = if (expanded == bundle.id) null else bundle.id },
                    subtitle = "$ready · $maps · ${fileSizeText(check.bytes)}")
                if (expanded == bundle.id) {
                    check.issue?.let { Notice(it, warning = true) }
                    val missing = check.changesFrom(sites)
                    if (bundle.name == label && missing.isNotEmpty()) Notice("新增或变化 · ${missing.joinToString("、") { it.name }}", warning = true)
                    ButtonRow {
                        TextAction("打开地图", { book.openBundle(bundle) })
                        TextAction("只补缺项", {
                            val current = if (label == bundle.name) sites else emptyList()
                            library.start(bundle.copy(scenes = (current + bundle.scenes).distinctBy { it.id }, updated = System.currentTimeMillis()))
                        }, enabled = active == null)
                        TextAction("移除", { deleting = check }, enabled = active == null)
                    }
                }
            }
            if (expanded == bundle.id) items(bundle.scenes, key = { "${bundle.id}/${it.id}" }) { scene ->
                val coverage = if (bundle.area.contains(scene.point.coordinate)) null else "底图范围外"
                val status = check.photoStatus(scene.id, active)
                ListRow(scene.name, { book.open(Page.View(scene)) }, subtitle = listOfNotNull(scene.badge, status, coverage).joinToString(" · "),
                    leading = { SceneThumbnail(scene) })
            }
        }
        item(key = "browsing-images") { BrowsingImages() }
    }
    deleting?.let { check ->
        InkDialog(
            onDismissRequest = { deleting = null }, title = { Text("移除这份离线资料？") },
            text = { Text("保留实拍、对比图、巡礼记录，以及其他行程共用的地图和参考图。") },
            confirmButton = { DialogAction("移除", { library.remove(check.bundle.id); deleting = null }, warning = true) },
            dismissButton = { DialogAction("取消", { deleting = null }) },
        )
    }
}

@Composable
private fun BrowsingImages() {
    val context = LocalContext.current
    val loader = remember(context) { SingletonImageLoader.get(context) }
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    suspend fun refresh(clear: Boolean) {
        busy = true
        try {
            info = withContext(Dispatchers.IO) {
                val disk = loader.diskCache ?: return@withContext null
                if (clear) {
                    disk.clear()
                    loader.memoryCache?.clear()
                }
                "占用 ${fileSizeText(disk.size)} · 最多 ${fileSizeText(disk.maxSize)}"
            }
        } catch (_: java.io.IOException) {
            info = "暂时读不到图片占用的空间"
        } finally { busy = false }
    }
    LaunchedEffect(loader) { refresh(clear = false) }
    SectionTitle("最近浏览的图片")
    info?.let { Notice(it) }
    Notice("再次查看时优先用手机里的图片，空间不足时自动清理")
    TextAction("清理浏览图片", { scope.launch { refresh(clear = true) } },
        Modifier.fillMaxWidth().testTag("clear_browsing_images"), enabled = !busy)
    Notice("离线资料、实拍和手帳记录会保留")
}
