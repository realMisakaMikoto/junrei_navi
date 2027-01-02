package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.ui.design.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private fun dated(millis: Long, zone: String, date: String) =
    Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone)).with(LocalDate.parse(date)).toInstant().toEpochMilli()

/** Only the explicitly chosen day can receive this arrival, even when adjacent days share a shot. */
internal fun JournalNote.atScene(site: Scene, day: JournalDay?): Visit {
    val stop = day?.stops?.find { it.scene.id == site.id }
    return Visit(scene = site, status = if (photo != null && site.isScene) Shooting.SHOT else Shooting.VISITED,
        dateMillis = dateMillis, zone = zone, note = note, photo = photo, id = id,
        dayId = day?.id?.takeIf { stop != null }, stopId = stop?.id)
}

@Composable
private fun NoteText(value: String, change: (String) -> Unit) {
    PaperField("个人笔记", value, change, "取景角度、光线或这次的故事", multiline = true, limit = 6000,
        modifier = Modifier.testTag("journal_body"))
}

@Composable
private fun SaveRecord(book: Book, page: Page.Editor, changed: Boolean, enabled: Boolean, save: () -> Unit) {
    val attachment = page.attachment
    // Keep only a flag on the page. The save action always uses the currently composed fields.
    SideEffect { page.changed = changed }
    if (page.exit != null && page === book.active) InkDialog(
        onDismissRequest = { page.exit = null },
        title = { Text("保存这次修改？") },
        text = {
            Text(when {
                enabled -> "放弃后，未保存的文字、配图和其他修改将丢失。"
                page is Page.Note -> "请先输入手记或添加照片，再保存。"
                else -> "请先补充提醒来源，再保存。"
            })
        },
        dismissButton = {
            DialogAction("放弃", { book.discardEdits(page) }, warning = true)
            DialogAction("继续编辑", { page.exit = null })
        },
        confirmButton = { DialogAction("保存", save, enabled = enabled && !attachment.busy, primary = true) },
    )
    InkButton(if (attachment.busy) "正在处理…" else "保存记录", save,
        Modifier.fillMaxWidth().padding(vertical = Space.s).testTag("journal_save"),
        enabled = enabled && !attachment.busy)
}

@Composable
internal fun NotePage(book: Book, journal: Journal, page: Page.Note) {
    val old = page.noteId?.let { id -> journal.notes.find { it.id == id } }
    if (page.noteId != null && old == null) {
        Notice("这篇手记已不在当前列表中。")
        return
    }
    val site = page.site
    val day = site?.let { journal.recordingDay(it, page.day) }
    val zone = old?.zone ?: day?.zone ?: ZoneId.systemDefault().id
    var customDate by rememberSaveable { mutableStateOf<String?>(null) }
    val initialDate = rememberSaveable { old?.date?.toString() ?: LocalDate.now(ZoneId.of(zone)).toString() }
    val date = customDate ?: initialDate
    var text by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
    val attachment = page.attachment
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    NoteText(text) { text = it }
                    PhotoPicker(book, page, attachment, old?.photo)
                    DateRow("记录日期", date) { customDate = it }
                }
                item {
                    if (site == null) {
                        OutlineButton("关联镜头（选填）", { book.open(Page.Record(attachTo = page)) },
                            Modifier.fillMaxWidth().testTag("journal_attach_scene"), enabled = !attachment.busy)
                        Notice("不选镜头也能保存。配图会收进「旅途随拍」。")
                    } else {
                        SectionTitle("关联镜头")
                        ListRow(site.name, { if (!attachment.busy) book.open(Page.Record(attachTo = page)) },
                            Modifier.testTag("journal_attach_scene"),
                            subtitle = listOfNotNull(site.workName, site.badge, "更换镜头").joinToString(" · "),
                            leading = { SceneThumbnail(site) })
                        if (day != null) Notice("关联 ${journal.journey(day.id)?.title.orEmpty()} · ${day.date}")
                        TextAction("取消关联", {
                            page.site = null
                            page.day = null
                        }, enabled = !attachment.busy)
                    }
                }
            }
        }
        SaveRecord(book, page,
            changed = text != old?.note.orEmpty() || date != initialDate,
            enabled = text.isNotBlank() || old?.photo != null || attachment.file != null,
        ) {
            val base = old ?: JournalNote(zone = zone)
            val note = base.copy(note = text.trim(), dateMillis = dated(base.dateMillis, zone, date))
            attachment.save(book, page) { photo ->
                if (site == null) {
                    book.store.saveNote(note, photo)
                    null
                } else book.store.saveVisit(note.atScene(site, day), photo)
            }
        }
    }
}

@Composable
internal fun VisitChoice(latest: Visit, separate: Boolean, onChange: (Boolean) -> Unit) {
    val time = DiaryEntry(latest).stamp.substringAfter(' ')
    SwitchRow("另记一次到访", separate, onChange, Modifier.testTag("visit_separate"))
    Notice(if (separate) "这次单独记录，保留 $time 的到访。" else "和 $time 的记录放在同一次到访里。")
}

@Composable
internal fun WritePage(book: Book, journal: Journal, page: Page.Write) {
    val scene = page.site
    val old = page.visit
    val day = journal.recordingDay(scene, page.day)
    val zone = old?.zone ?: day?.zone ?: ZoneId.systemDefault().id
    val initialDate = rememberSaveable { old?.date?.toString() ?: LocalDate.now(ZoneId.of(zone)).toString() }
    var date by rememberSaveable { mutableStateOf(initialDate) }
    val stop = day?.stops?.find { it.scene.id == scene.id }?.id ?: page.route?.fallbackStop(scene)
    val latest = remember(journal.visits, scene.id, date, stop) {
        if (old == null) journal.latestAtStop(scene, stop, LocalDate.parse(date)) else null
    }
    var separate by rememberSaveable(date, stop) { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
    var tip by rememberSaveable { mutableStateOf(old?.tip.orEmpty()) }
    val initialOrigin = old?.source?.ifBlank { null } ?: "本人现场记录"
    var origin by rememberSaveable { mutableStateOf(initialOrigin) }
    var state by rememberSaveable { mutableStateOf(old?.status ?: Shooting.VISITED) }
    val attachment = page.attachment
    Column {
        Box(Modifier.weight(1f)) {
            BookList {
                item {
                    SectionTitle(page.route?.title(scene) ?: scene.name)
                    val info = listOfNotNull(scene.workName, scene.badge).joinToString(" · ")
                    if (info.isNotBlank()) Notice(info)
                    if (day == null) Notice("单独记录 · 保存在本机")
                    else Notice("关联 ${journal.journey(day.id)?.title.orEmpty()} · ${day.date}")
                    NoteText(note) { note = it }
                    PhotoPicker(book, page, attachment, old?.photo)
                    DateRow("到访日期", date) { date = it }
                    if (latest != null) VisitChoice(latest, separate) { separate = it }
                }
                item {
                    val statuses = if (scene.isScene) Shooting.entries else listOf(Shooting.VISITED, Shooting.BLOCKED)
                    if (attachment.file != null && scene.isScene) Notice("配图保存后，这个镜头会计入已拍。")
                    for (status in statuses) ChoiceRow(status.label, status == state, { state = status })
                }
                item {
                    PaperField("现场提醒", tip, { tip = it }, "施工、入口变化、拍摄限制", multiline = true, limit = 2000)
                    if (tip.isNotBlank()) PaperField("提醒来源", origin, { origin = it }, "例如 车站公告", limit = 300)
                    Notice("存在本机，只有主动勾选的内容才会放进同行副本。")
                }
            }
        }
        SaveRecord(book, page,
            changed = note != old?.note.orEmpty() || date != initialDate || separate ||
                tip != old?.tip.orEmpty() || (tip.isNotBlank() && origin != initialOrigin) ||
                state != (old?.status ?: Shooting.VISITED),
            enabled = tip.isBlank() || origin.isNotBlank(),
        ) {
            val base = old ?: JournalNote(zone = zone).atScene(scene, day).copy(stopId = stop)
            val visit = base.copy(status = state, dateMillis = dated(base.dateMillis, zone, date), note = note.trim(),
                tip = tip.trim(), source = origin.trim().takeIf { tip.isNotBlank() }.orEmpty())
            attachment.save(book, page) { book.store.saveVisit(visit, it, separate) }
        }
    }
}
