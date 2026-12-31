package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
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
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import cn.anitabi.navigator.ui.home.layers.Screenshot
import coil3.compose.AsyncImage

@Composable
internal fun HistoryPage(book: Book, journal: Journal, page: Page.History) {
    var retakes by rememberSaveable { mutableStateOf(false) }
    var byWork by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val entries = remember(journal.visits, journal.notes, page.work) {
        journal.entries().filter { page.work == null || it.workId == page.work }
    }
    val visits = remember(entries) { entries.mapNotNull { it.visit } }
    val outstanding = remember(visits) { visits.retakeIds() }
    val perWork = remember(visits) { visits.filter { it.scene.isScene }.groupBy { it.scene.work?.subjectId } }
    val groups = remember(entries, query, retakes, byWork) {
        entries.historyGroups(byWork, query, outstanding.takeIf { retakes })
    }
    BookList {
        item {
            if (entries.isEmpty()) {
                EmptyNote("还没有巡礼记录", action = "记一笔", onAction = { book.open(Page.Note()) })
            } else {
                if (page.work != null) entries.first().scene?.workName?.let { SectionTitle(it) }
                Segmented(listOf("按日期", "按作品"), if (byWork) 1 else 0, { byWork = it == 1 },
                    optionTag = { if (it == 0) "journal_by_date" else "journal_by_work" })
                PaperField("搜索记录", query, { query = it }, "作品、地点、笔记或日期")
                if (outstanding.isNotEmpty() || retakes) SwitchRow("只看待补拍 · ${outstanding.size}", retakes, { retakes = it })
                if (groups.isEmpty()) NoticeAction("没有匹配的记录", "显示全部", { retakes = false; query = "" })
            }
        }
        groups.forEach { group ->
            item {
                SectionTitle(group.title)
                val work = group.entries.first().workId
                if (byWork && work != null) {
                    val all = perWork[work].orEmpty()
                    Notice("已拍 ${all.collectedIds().size} · 待补拍 ${all.retakeIds().size}")
                }
            }
            items(group.entries, key = { it.id }) { row ->
                HistoryRow(book, row, pending = !row.shared && row.scene?.id in outstanding)
            }
        }
        if (entries.isNotEmpty()) item { TextAction("再记一笔", { book.open(Page.Note()) }, Modifier.fillMaxWidth()) }
    }
}

@Composable
internal fun EntryRow(book: Book, visit: Visit) = HistoryRow(book, DiaryEntry(visit))

@Composable
internal fun HistoryRow(book: Book, row: DiaryEntry, pending: Boolean = false) {
    val status = when {
        row.shared -> "同行"
        pending -> "待补拍"
        row.photoCount > 0 && row.members.size > 1 -> "已到访 · 已拍 ${row.photoCount} 张"
        row.visit?.status == Shooting.RETAKE -> "当时待补拍"
        else -> row.visit?.status?.label
    }
    val time = listOfNotNull(row.scene?.badge, row.stamp, status).joinToString(" · ")
    val excerpt = row.visit?.tip?.ifBlank { row.text }?.takeIf { it.isNotBlank() }
    val image = row.photo ?: row.visit?.comparison
    ListRow(row.title, { row.open(book) }, Modifier.testTag("journal_entry_${row.id}"),
        subtitle = listOfNotNull(time, excerpt).joinToString("\n"),
        leading = if (image == null && row.scene == null) null else {
            {
                if (image != null) JournalPhoto(book, image, "记录照片", Modifier.size(72.dp, 56.dp).clip(Shapes.card))
                else row.scene?.let { SceneThumbnail(it) }
            }
        })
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
private fun PersonalNote(text: String) {
    if (text.isNotEmpty()) {
        SectionTitle("个人笔记")
        Text(text, Modifier.testTag("journal_read_body"), color = LocalAppColors.current.ink,
            style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SavedPicture(book: Book, file: FrameFile, label: String) {
    SectionTitle(label)
    if (book.store.media(file).isFile) {
        JournalPhoto(book, file, "放大$label",
            Modifier.fillMaxWidth().heightIn(max = 440.dp).clip(Shapes.card)
                .clickable { book.open(Page.Photo(file, label)) }, ContentScale.Fit)
        ExportPhotoAction(book, file, Modifier.fillMaxWidth().padding(top = Space.s))
    } else Notice("这张照片在本机缺失。", warning = true)
}

@Composable
internal fun ReadNotePage(book: Book, journal: Journal, page: Page.ReadNote) {
    val note = journal.notes.find { it.id == page.noteId }
    if (note == null) {
        // Linking a loose photo or note to a shot keeps its original ID and detail destination.
        ReviewPage(book, journal, remember(page.noteId) { Page.Review(page.noteId) })
        return
    }
    BookList {
        item {
            Notice(DiaryEntry(note).stamp)
            note.photo?.let { SavedPicture(book, it, "旅途随拍") }
            PersonalNote(note.note)
            OutlineButton("编辑手记", { book.open(Page.Note(note.id)) },
                Modifier.fillMaxWidth().padding(top = Space.m).testTag("journal_edit"))
        }
    }
}

@Composable
internal fun ReviewPage(book: Book, journal: Journal, page: Page.Review) {
    var current by rememberSaveable(page.visitId) { mutableStateOf(page.visitId) }
    val visit = journal.visits.firstOrNull { it.id == current }
    if (visit == null) {
        Notice("找不到这条记录。")
        return
    }
    val pending = remember(journal.visits, visit.scene.id) { visit.scene.id in journal.visits.retakeIds() }
    val members = remember(journal.visits, visit) {
        val key = visit.visitKey
        journal.visits.filter { it.visitKey == key }.sortedBy { it.dateMillis }
    }
    val settled = hasSettledOn(pending)
    val scene = visit.scene
    var showReference by rememberSaveable { mutableStateOf(false) }
    val reference = scene.point.imageUrl
    if (showReference && reference != null) {
        DiscoveryImageViewer(reference, "动画参考图 · ${scene.name}", onClose = { showReference = false })
    }
    BookList {
        item {
            SectionTitle(scene.name)
            if (members.size > 1) {
                val first = DiaryEntry(members.first()).stamp
                Notice("$first 到访 · ${members.count { it.photo != null }} 张实拍")
                val photos = members.filter { it.photo != null }.mapIndexed { index, it -> it.id to index + 1 }.toMap()
                val choices = rememberLazyListState()
                LaunchedEffect(current, members) {
                    val active = members.indexOf(visit)
                    if (active >= 0 && choices.layoutInfo.visibleItemsInfo.none { it.index == active }) choices.scrollToItem(active)
                }
                LazyRow(state = choices, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    items(members, key = { it.id }) { item ->
                        val time = DiaryEntry(item).stamp.substringAfter(' ')
                        val label = photos[item.id]?.let { "第 $it 张" } ?: item.status.label
                        ToggleChip("$time $label", item.id == current, { current = item.id },
                            Modifier.testTag("visit_member_${item.id}"))
                    }
                }
            }
            val who = if (visit.shared) "同行记录" else "当次${visit.status.label}"
            Notice(listOfNotNull(scene.workName, scene.badge, DiaryEntry(visit).stamp, who).joinToString(" · "))
            if (book.inJournal && !visit.shared) LinkedDay(book, journal, visit)
            if (scene.isScene && visit.photo != null) {
                SectionTitle("动画参考图")
                if (reference != null) Screenshot(reference, scene.name, onClick = { showReference = true })
                else Notice("暂无参考图")
            }
        }
        visit.photo?.let { item { SavedPicture(book, it, "实拍照片") } }
        item {
            PersonalNote(visit.note)
            if (visit.tip.isNotEmpty()) {
                SectionTitle("现场提醒 · ${visit.source}")
                Text(visit.tip, color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyLarge)
            }
        }
        visit.comparison?.let { item { SavedPicture(book, it, "合成对比图") } }
        item {
            TextAction("查看机位", { book.open(Page.View(scene, visit.dayId)) }, Modifier.fillMaxWidth())
            if (!visit.shared) {
                if (scene.isScene) TextAction(if (pending) "取消待补拍" else "标记待补拍", {
                    if (settled) book.edit { it.markRetake(scene, !pending) }
                }, Modifier.fillMaxWidth().testTag("journal_toggle_retake"))
                OutlineButton("编辑这次记录", { book.open(Page.Write(scene, visit.dayId, visit)) },
                    Modifier.fillMaxWidth().testTag("journal_edit"))
                VisitGrouping(book, journal, visit, members.size > 1)
            }
        }
    }
}

@Composable
private fun VisitGrouping(book: Book, journal: Journal, visit: Visit, grouped: Boolean) {
    val choices = remember(journal.visits, visit) {
        journal.visits.filter { visit.canJoin(it) }.visitRows()
    }
    var choosing by rememberSaveable(visit.id) { mutableStateOf(false) }
    val settled = hasSettledOn(choosing)
    if (grouped) TextAction("将这条记录另记为一次到访", {
        book.edit { it.regroup(visit, null) }
    }, Modifier.fillMaxWidth().testTag("visit_split"))
    if (choices.isEmpty()) return
    TextAction(if (choosing) "取消合并" else "并入同日的另一次到访", { if (settled) choosing = !choosing },
        Modifier.fillMaxWidth().testTag("visit_join"))
    if (choosing) {
        Notice("选择同一镜头的到访。只移动当前这条记录，照片和笔记都会保留。")
        choices.forEach { row ->
            val target = requireNotNull(row.visit)
            ListRow("${row.stamp} · ${target.status.label}", {
                if (settled) {
                    choosing = false
                    book.edit { it.regroup(visit, target) }
                }
            }, Modifier.testTag("visit_target_${row.id}"), subtitle = row.text.ifBlank { null },
                leading = row.photo?.let { file -> { JournalPhoto(book, file, "实拍", Modifier.size(64.dp, 48.dp)) } })
        }
    }
}

@Composable
internal fun PhotoPage(book: Book, page: Page.Photo) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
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
        ExportPhotoAction(book, page.file, Modifier.align(Alignment.BottomCenter).padding(Space.l))
    }
}
