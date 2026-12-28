package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun List<Visit>.retakeIds(): Set<String> = asSequence()
    .filterNot { it.shared }.sortedByDescending { it.dateMillis }.distinctBy { it.scene.id }
    .filter { it.status == Shooting.RETAKE }.map { it.scene.id }.toSet()

@Composable
internal fun HistoryPage(book: Book, journal: Journal, page: Page.History) {
    var retakes by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val entries = remember(journal.visits, page.work) {
        journal.visits.filter { page.work == null || it.scene.work?.subjectId == page.work }.sortedByDescending { it.dateMillis }
    }
    val outstanding = remember(entries) { entries.retakeIds() }
    val works = remember(entries, query, retakes) {
        val candidates = if (retakes) entries.filterNot { it.shared }.distinctBy { it.scene.id }
            .filter { it.scene.id in outstanding } else entries
        candidates.filter { visit ->
            query.isBlank() || listOfNotNull(visit.scene.name, visit.scene.workName, visit.note, visit.tip, visit.date.toString())
                .any { it.contains(query.trim(), ignoreCase = true) }
        }.groupBy { it.scene.work?.subjectId }
    }
    BookList {
        item {
            if (entries.isEmpty()) {
                EmptyNote("还没有巡礼记录，选个地点记下第一次到访", action = "拍照或记一笔", onAction = { book.open(Page.Record()) })
            } else {
                PaperField("搜索记录", query, { query = it }, "作品、地点、笔记或日期")
                if (outstanding.isNotEmpty() || retakes) SwitchRow("只看待补拍 · ${outstanding.size}", retakes, { retakes = it })
                if (works.isEmpty()) NoticeAction("没有匹配的记录", "显示全部", { retakes = false; query = "" })
                TextAction("再记一笔", { book.open(Page.Record()) })
            }
        }
        works.forEach { (work, visits) ->
            val own = visits.filterNot { it.shared }
            val unique = own.filter { it.scene.isScene }.distinctBy { it.scene.id }
            item {
                val title = visits.first().scene.workName ?: "自选地点"
                val text = if (work == null) "${visits.size} 条记录" else
                    "${unique.size} 个镜头 · ${unique.count { it.status == Shooting.SHOT }} 已拍 · ${unique.count { it.status == Shooting.RETAKE }} 待补拍"
                SectionTitle(title)
                Notice(text)
            }
            items(visits, key = { it.id }) { EntryRow(book, it) }
        }
    }
}

@Composable
internal fun EntryRow(book: Book, visit: Visit) {
    val date = Instant.ofEpochMilli(visit.dateMillis).atZone(ZoneId.of(visit.zone)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    val prefix = if (visit.shared) "同行" else visit.status.label
    val line = listOfNotNull("$date · $prefix", visit.tip.ifBlank { visit.note }.ifEmpty { null }).joinToString("\n")
    ListRow(visit.scene.name, { book.open(Page.Review(visit.id)) }, subtitle = line,
        leading = {
            val image = visit.photo ?: visit.comparison
            if (image != null) AsyncImage(book.store.media(image), null,
                Modifier.size(72.dp, 56.dp).clip(Shapes.card), contentScale = ContentScale.Crop)
            else SceneThumbnail(visit.scene)
        })
}

@Composable
internal fun WritePage(book: Book, journal: Journal, page: Page.Write) {
    val scene = page.site
    val old = page.visit
    val day = page.day?.let(journal::day)
    val zone = old?.zone ?: day?.zone ?: ZoneId.systemDefault().id
    var date by rememberSaveable { mutableStateOf((old?.date ?: LocalDate.now(ZoneId.of(zone))).toString()) }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
    var tip by rememberSaveable { mutableStateOf(old?.tip.orEmpty()) }
    var origin by rememberSaveable { mutableStateOf(old?.source ?: "本人现场记录") }
    var state by rememberSaveable { mutableStateOf(old?.status ?: Shooting.VISITED) }
    val base = remember { old ?: Visit(scene, state, zone = zone, dayId = page.day, stopId = day?.stops?.find { it.scene.id == scene.id }?.id) }
    val journalEntry = book.inJournal
    val save: @Composable () -> Unit = {
        InkButton("保存记录", {
            val instant = Instant.ofEpochMilli(base.dateMillis).atZone(ZoneId.of(zone)).with(LocalDate.parse(date)).toInstant()
            val visit = base.copy(status = state, dateMillis = instant.toEpochMilli(), note = note.trim(), tip = tip.trim(),
                source = origin.trim().takeIf { tip.isNotBlank() }.orEmpty())
            book.commit({ it.record(visit) }) {
                book.back()
                if (old == null && journalEntry) book.open(Page.Review(visit.id))
            }
        }, Modifier.fillMaxWidth().testTag("journal_save"), enabled = tip.isBlank() || origin.isNotBlank())
    }
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    SectionTitle(scene.name)
                    if (journalEntry) Notice(if (day == null || base.stopId == null) "单独记录 · 保存在本机"
                        else "关联 ${journal.journey(day.id)?.title} · ${day.date}")
                    DateRow("到访日期", date) { date = it }
                    val statuses = if (scene.personal) listOf(Shooting.VISITED, Shooting.BLOCKED) else Shooting.entries
                    for (status in statuses) ChoiceRow(status.label, status == state, { state = status })
                }
                item {
                    PaperField("个人笔记", note, { note = it }, "取景角度、光线或这次的故事", multiline = true, limit = 6000)
                    PaperField("现场提醒", tip, { tip = it }, "施工、入口变化、拍摄限制", multiline = true, limit = 2000)
                    if (tip.isNotBlank()) PaperField("提醒来源", origin, { origin = it }, limit = 300)
                    Notice("存在本机，只有主动勾选的内容才会放进同行副本。")
                    if (!journalEntry) save()
                }
            }
        }
        if (journalEntry) Box(Modifier.padding(vertical = Space.s)) { save() }
    }
}

@Composable
private fun LinkedDay(book: Book, journal: Journal, visit: Visit) {
    val day = visit.dayId?.let(journal::day)
    if (day == null || day.stops.none { it.id == visit.stopId }) {
        Notice("单独记录 · 已保存在本机")
    } else {
        val title = journal.journey(day.id)?.title.orEmpty()
        ListRow("$title · ${day.date}", {
            val open = book.pages.stack.lastOrNull { it is Page.Day } as? Page.Day
            if (open?.id == day.id) {
                while (book.active !== open) book.back()
            } else book.open(Page.Day(day.id))
        }, subtitle = "查看当天安排 · ${day.progress}")
    }
}

@Composable
private fun ReviewHeading(book: Book, journal: Journal, visit: Visit) {
    SectionTitle(visit.scene.name)
    val who = if (visit.shared) "同行记录" else visit.status.label
    Notice(listOfNotNull(visit.scene.workName, visit.scene.badge, visit.date.toString(), who).joinToString(" · "))
    if (book.inJournal && !visit.shared) LinkedDay(book, journal, visit)
}

@Composable
internal fun ReviewPage(book: Book, journal: Journal, page: Page.Review) {
    val visit = journal.visits.firstOrNull { it.id == page.visitId } ?: return
    BookList {
        item {
            ReviewHeading(book, journal, visit)
            if (visit.note.isNotEmpty()) {
                SectionTitle("个人笔记")
                Text(visit.note, color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyLarge)
            }
            if (visit.tip.isNotEmpty()) {
                SectionTitle("现场提醒 · ${visit.source}")
                Text(visit.tip, color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyLarge)
            }
        }
        items(visit.files, key = { it.name }) { file ->
            val label = if (file == visit.comparison) "对比图" else "实拍照片"
            SectionTitle(label)
            val copy = book.store.media(file)
            if (copy.isFile) AsyncImage(copy, "放大$label",
                Modifier.fillMaxWidth().heightIn(max = 440.dp).clip(Shapes.card)
                    .clickable { book.open(Page.Photo(file, label)) }, contentScale = ContentScale.Fit)
            else Notice("这张照片在本机缺失。", warning = true)
        }
        item {
            TextAction("查看机位", { book.open(Page.View(visit.scene, visit.dayId)) }, Modifier.fillMaxWidth())
            if (!visit.shared) OutlineButton("编辑这次记录", { book.open(Page.Write(visit.scene, visit.dayId, visit)) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun PhotoPage(book: Book, page: Page.Photo) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        AsyncImage(
            book.store.media(page.file), page.name,
            Modifier.fillMaxSize().pointerInput(page.file) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    val x = size.width * (scale - 1) / 2
                    val y = size.height * (scale - 1) / 2
                    offset = androidx.compose.ui.geometry.Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
                }
            }.graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            contentScale = ContentScale.Fit,
        )
        OutlineButton("返回", book::back, Modifier.align(Alignment.TopEnd).padding(Space.l))
    }
}
