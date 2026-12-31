package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.navigation.bearingBetween
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import cn.anitabi.navigator.ui.home.layers.Screenshot
import cn.anitabi.navigator.ui.map.rememberPhoneHeading
import cn.anitabi.navigator.ui.navigation.rememberNow
import java.net.URI
import kotlin.math.roundToInt

/** A shared place or an adjacent camera angle in the same work. Physical proximity is not a visit. */
@Composable
internal fun nearbyShots(book: Book, scene: Scene, route: NavigationFrames? = null): List<Scene> {
    val snapshot by book.app.discoveryRepository.state.collectAsStateWithLifecycle()
    val downloads by book.app.offlineLibrary.checks.collectAsStateWithLifecycle()
    val journal by book.store.state.collectAsStateWithLifecycle()
    val index = snapshot.snapshot
    LaunchedEffect(scene.id) {
        scene.work?.subjectId?.let { book.app.discoveryRepository.ensureSubjectDetails(it) }
    }
    return remember(scene, index, downloads, journal.favorites, journal.journeys, route) {
        if (scene.personal) return@remember listOf(scene)
        val work = index?.subjects?.find { it.id == scene.work?.subjectId }
        val known = index?.points?.filter { it.subjectId == scene.work?.subjectId }?.associateBy { it.id }.orEmpty()
        fun enrich(site: Scene) = known[site.id]?.let { site.withDetails(it, work) } ?: site
        val saved = route?.stops.orEmpty().asSequence() + downloads.asSequence().flatMap { it.bundle.scenes } + journal.favorites.asSequence().map { it.scene } +
            journal.journeys.asSequence().flatMap { it.days }.flatMap { it.stops }.map { it.scene }
        val selected = enrich(scene)
        val shots = (sequenceOf(selected) + saved.map { enrich(it) } + known.values.asSequence().map { it.asScene(work) }).filter {
            it.id == scene.id || it.work?.subjectId == selected.work?.subjectId &&
                (selected.group != null && selected.group == it.group ||
                    TourOptimizer.haversineMeters(selected.point.coordinate, it.point.coordinate) <= 55.0)
        }.distinctBy { it.id }
        shots.sortedWith(compareBy<Scene> { it.id != selected.id }.then(frameOrder)).toList()
    }
}

@Composable
internal fun ScenePage(book: Book, journal: Journal, page: Page.View, hits: List<Scene> = emptyList()) {
    val areas by book.app.placeGuide.areas.collectAsStateWithLifecycle()
    val route = page.route
    val shots = nearbyShots(book, page.site, route)
    val scene = shots.first()
    val favorite = journal.favorites.find { it.scene.id == scene.id }
    val entries = remember(journal.visits, scene.id, scene.work?.subjectId) {
        journal.visits.filter { it.scene.id == scene.id && it.scene.work?.subjectId == scene.work?.subjectId }.visitRows()
    }
    val source = book.pages.stack.getOrNull(book.pages.stack.indexOf(page) - 1)
    val day = journal.recordingDay(scene, page.day)
    val venue = remember(shots) { venueScenes(shots).first().sortedWith(frameOrder) }
    val frames = remember(hits, venue, shots) {
        if (hits.size < 2) venue else {
            val details = shots.associateBy { it.id }
            (hits.map { details[it.id] ?: it } + venue).distinctBy { it.id }
        }
    }
    val others = remember(shots, frames) {
        val ids = frames.mapTo(hashSetOf()) { it.id }
        shots.filterNot { it.id in ids }
    }
    val retakes = remember(journal.visits) { journal.visits.retakeIds() }
    val uriHandler = LocalUriHandler.current
    var enlarged by rememberSaveable(scene.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    if (scene.point.imageUrl != null) Screenshot(scene.point.imageUrl, scene.name,
                        Modifier.testTag("scene_reference"), caption = scene.badge, onClick = { enlarged = true })
                    else if (!scene.personal) Notice("暂无参考图，可以拍摄实景并记录机位。")
                    if (hits.isEmpty()) Text(route?.title(scene) ?: scene.name, color = LocalAppColors.current.ink, style = MaterialTheme.typography.titleLarge)
                    val subtitle = listOfNotNull(scene.workName, areas?.label(scene.point.coordinate),
                        scene.badge.takeIf { scene.point.imageUrl == null }).joinToString(" · ")
                    if (subtitle.isNotBlank()) Notice(subtitle)
                    if (hits.size > 1) FramePicker(frames, scene, enabled = true, retakes = retakes, route = route) { page.site = it }
                    SceneActions(book, journal, page.day.takeIf { route == null }, scene, favorite != null)
                    if (day != null) Notice("${journal.journey(day.id)?.title} · ${day.date} · ${day.stops.first { it.scene.id == scene.id }.statusLabel}")
                    else if (page.day != null) Notice("这个镜头还没加入当天行程，拍摄和手记将单独保存。")
                    if (hits.size < 2 && venue.size > 1) {
                        SectionTitle("同一地点 · ${venue.size} 个镜头")
                        FramePicker(venue, scene, enabled = true, retakes = retakes, route = route) { page.site = it }
                    }
                    val choosing = when (source) {
                        is Page.Pick -> !source.recording
                        is Page.Favorites -> !source.recording && !source.browsing
                        is Page.Day -> source.distributing
                        else -> false
                    }
                    if (choosing) SelectScene(book, journal, source, scene)
                    Compass(scene, book)
                    if (route == null) ButtonRow {
                        if (book.mapPage == null) TextAction("地图上看", { book.showOnMap(scene) })
                        if (venue.size > 1) TextAction("安排这里的全部镜头", { book.open(Page.Add(venue)) })
                    }
                    if (favorite != null) SwitchRow("愿望清单", favorite.wish, { on -> book.edit { it.favorite(scene, on) } })
                }
                val previous = entries.firstOrNull { !it.shared }?.visit
                if (previous != null) item {
                    SectionTitle("我的上次记录 · ${previous.date}")
                    Notice(listOf(previous.status.label, previous.tip).filter(String::isNotBlank).joinToString(" · "),
                        warning = previous.status == Shooting.BLOCKED || previous.status == Shooting.RETAKE)
                    if (previous.source.isNotBlank()) Notice("记录来源 · ${previous.source}")
                }
                if (!scene.personal) item { PlaceInfo(book, scene) }
                if (others.isNotEmpty()) item { SectionTitle("同组或附近 · ${others.size} 个镜头") }
                items(others, key = { "shot-" + it.id }) { other ->
                    SceneRow(other, { book.open(Page.View(other, page.day, route)) }, "待补拍".takeIf { other.id in retakes },
                        number = route?.number(other))
                }
                item {
                    SectionTitle("现场资料")
                    scene.description?.let { Notice(it) }
                    scene.point.origin?.takeIf { it.isNotBlank() }?.let { Notice("来源 · $it") }
                    scene.point.originUrl?.takeIf { url -> runCatching { URI(url).scheme in setOf("https", "http") }.getOrDefault(false) }?.let { url ->
                        TextAction("查看资料来源", { runCatching { uriHandler.openUri(url) } })
                    }
                    scene.work?.subjectId?.takeIf { it > 0 }?.let { id ->
                        TextAction("在 Anitabi 查看公开资料", { runCatching { uriHandler.openUri("https://anitabi.cn/map?bangumiId=$id") } })
                    }
                    TextAction("准备这个街区和镜头", { book.open(Page.Offline(shots, scene.name)) }, Modifier.fillMaxWidth())
                }
                if (entries.isNotEmpty()) item { SectionTitle("历次巡礼 · ${entries.size}") }
                items(entries, key = { it.id }) { row -> HistoryRow(book, row) }
            }
        }
        ButtonRow(Modifier.padding(vertical = Space.s)) {
            OutlineButton("记一笔", { book.open(Page.Write(scene, day?.id, route = route)) },
                Modifier.testTag("scene_note"), icon = Icons.Rounded.Edit)
            InkButton("对照拍摄", { book.open(Page.Camera(scene, page.day, route)) },
                Modifier.testTag("scene_camera"), icon = Icons.Rounded.CameraAlt)
        }
    }
    if (enlarged) SceneViewer(scene, if (hits.size > 1) frames + others else shots, { enlarged = false }, route) {
        page.site = it
    }
}

private val frameOrder = compareBy<Scene>({ it.episode?.toIntOrNull() }, { it.episode }, { it.timecodeSeconds }, { it.id })

@Composable
private fun SceneActions(book: Book, journal: Journal, dayId: String?, scene: Scene, saved: Boolean) {
    val target = dayId?.let(journal::day)
    val nav by NavigationRuntime.state.collectAsStateWithLifecycle()
    val now = rememberNow()
    val readOnly = target != null && (target.isPast(now) || nav.isInHand && nav.plan?.schedule?.dayId == target.id)
    val assigned = target?.allSites?.any { it.id == scene.id } == true
    val label = when {
        target == null -> "加入行程"
        assigned || readOnly -> "查看 ${target.date}"
        else -> "加入 ${target.date}"
    }
    ButtonRow(Modifier.padding(vertical = Space.s)) {
        if (!scene.personal) OutlineButton(if (saved) "已收藏" else "收藏", {
            book.edit { it.favorite(scene, if (saved) null else true) }
        }, Modifier.testTag("scene_favorite"), icon = if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder)
        OutlineButton(label, { book.requestAssignment(scene, dayId) }, Modifier.testTag("scene_plan"),
            enabled = dayId == null || target != null, icon = Icons.Rounded.Route)
    }
}

@Composable
private fun SelectScene(book: Book, journal: Journal, source: Page?, scene: Scene) {
    val (target, selected) = when (source) {
        is Page.Pick -> source.dayId to source.chosen.any { it.id == scene.id }
        is Page.Favorites -> source.dayId to (scene.id in source.ids)
        is Page.Day -> source.id to (scene.id in source.chosenIds)
        else -> return
    }
    val day = target?.let(journal::day)
    if (day?.allSites?.any { it.id == scene.id } == true ||
        day != null && (day.isPast(java.time.Instant.now()) || dayIsGuided(day.id))) return
    val label = if (selected) "取消选取" else "选取这个地点"
    InkButton(if (day == null) label else "$label · ${day.date}", {
        when (source) {
            is Page.Pick -> source.chosen = if (selected) source.chosen.filterNot { it.id == scene.id } else source.chosen + scene
            is Page.Favorites -> source.ids = if (selected) source.ids - scene.id else source.ids + scene.id
            is Page.Day -> source.chosenIds = if (selected) source.chosenIds - scene.id else source.chosenIds + scene.id
        }
        book.back()
    }, Modifier.fillMaxWidth().padding(bottom = Space.s))
}

@Composable
private fun Compass(scene: Scene, book: Book) {
    val home by book.discovery.state.collectAsStateWithLifecycle()
    val nav by NavigationRuntime.state.collectAsStateWithLifecycle()
    val guiding = nav.isRunning
    val origin = if (guiding) nav.currentLocation.takeUnless { nav.isLocationStale || nav.isLocationLost }
        else home.location.takeUnless { home.isLocationStale }
    val target = scene.point.coordinate
    if (origin == null) {
        Notice(target.numbers())
        return
    }
    val distance = TourOptimizer.haversineMeters(origin, target)
    val bearing = bearingBetween(origin, target)
    val precise = if (guiding) !nav.isExactLocationMissing && (nav.currentLocationAccuracyMeters ?: 100.0) <= 40.0
        else !home.isLocationApproximate && (home.locationAccuracyMeters ?: 100.0) <= 40.0
    val heading by rememberPhoneHeading(origin, precise && distance > 8)
    Row(Modifier.fillMaxWidth().padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
        if (precise && heading != null && distance > 8) {
            Icon(Icons.Rounded.Navigation, "目标方位", Modifier.size(32.dp).rotate(bearing - (heading ?: 0f)), tint = LocalAppColors.current.ink)
            Spacer(Modifier.width(Space.s))
        }
        Text(CommonCopy.straightDistance(distance) + if (precise && distance > 8) " · 方位 ${bearing.roundToInt()}°" else "",
            style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.inkMuted)
    }
}

@Composable
internal fun FramePicker(
    scenes: List<Scene>, selected: Scene, enabled: Boolean, retakes: Set<String> = emptySet(),
    route: NavigationFrames? = null, select: (Scene) -> Unit,
) {
    if (scenes.size <= 1) return
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(10.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = Space.m)) {
        // Leave room for a readable place name and the episode even on a narrow phone.
        val columns = minOf(if (route == null) 3 else 2, scenes.size)
        val gap = Space.s
        val width = ((maxWidth - gap * (columns - 1) - if (scenes.size > columns) 24.dp else 0.dp) / columns)
            .coerceIn(if (route == null) 76.dp else 138.dp, if (route == null) 154.dp else 192.dp)
        val active = scenes.indexOfFirst { it.id == selected.id }
        val state = rememberLazyListState(initialFirstVisibleItemIndex = active.coerceAtLeast(0))
        LaunchedEffect(active, selected.id) {
            val view = state.layoutInfo
            if (active >= 0 && view.visibleItemsInfo.none {
                it.index == active && it.offset >= view.viewportStartOffset && it.offset + it.size <= view.viewportEndOffset
            }) state.scrollToItem(active)
        }
        LazyRow(Modifier.selectableGroup().testTag("frame_picker"), state = state, horizontalArrangement = Arrangement.spacedBy(gap)) {
            itemsIndexed(scenes, key = { _, site -> site.id }) { index, site ->
                val current = selected.id == site.id
                val frame = site.badge ?: "镜头 ${index + 1}"
                val retake = site.id in retakes
                val label = listOfNotNull(route?.label(site) ?: "镜头 ${index + 1}", site.name, site.badge,
                    "待补拍".takeIf { retake }).joinToString("，")
                Column(
                    Modifier.width(width).clip(shape)
                        .selectable(current, enabled, Role.RadioButton) { select(site) }
                        .semantics { contentDescription = label },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (route != null) {
                        Text(route.title(site), Modifier.fillMaxWidth().padding(horizontal = Space.xs).clearAndSetSemantics {},
                            color = if (current) c.planInk else c.ink, style = MaterialTheme.typography.labelLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FrameBadge(frame, current)
                    }
                    DiscoveryImage(
                        site.point.imageUrl, AnitabiImageVariant.THUMBNAIL,
                        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clearAndSetSemantics {}
                            .then(if (current) Modifier.border(2.dp, c.planInk, shape) else Modifier)
                            .padding(3.dp).clip(RoundedCornerShape(7.dp)), compact = true,
                    )
                    if (route == null) FrameBadge(frame, current, Modifier.padding(top = Space.xs))
                    if (retake) Text("待补拍", Modifier.clearAndSetSemantics {}, color = c.ink, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun FrameBadge(frame: String, current: Boolean, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Row(modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
        if (current) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = c.planInk)
        Text(frame, color = if (current) c.planInk else c.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}
