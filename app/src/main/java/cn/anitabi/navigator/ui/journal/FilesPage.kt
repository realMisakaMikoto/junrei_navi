package cn.anitabi.navigator.ui.journal

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.offline.fileSizeText
import cn.anitabi.navigator.ui.design.*
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FilesPage(book: Book, journal: Journal, page: Page.Files) {
    val context = LocalContext.current.applicationContext
    val scope = book.pages.work
    var check by page::check
    var busy by page::busy
    var message by page::message
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val source = check?.takeIf { it.ok }?.transfer
        if (uri != null && source == null) message = "备份内容已变化，请重新核对。"
        if (uri != null && source != null) scope.launch {
            busy = true
            message = runCatching {
                withContext(Dispatchers.IO) {
                    val current = book.app.checkBackup(book.store.state.value)
                    require(current.ok && current.transfer == source) { "内容已变化" }
                    val out = requireNotNull(context.contentResolver.openOutputStream(uri, "w"))
                    out.use { source.writeArchive(it, book.store::media) }
                }
                "已保存完整备份，含 ${source.photos} 张实拍、${source.comparisons} 张对比图。"
            }.getOrElse { if (it.message == "内容已变化") "资料刚有更新，请重新核对后再保存。" else "备份未完成，请检查文件和目标空间后重试。" }
            busy = false
        }
    }
    val footprints = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/geo+json")) { uri ->
        if (uri != null) scope.launch {
            message = runCatching {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "w")).bufferedWriter().use { it.write(journal.footprintGeoJson()) }
                }
                "已保存足迹文件。"
            }.getOrElse { "未能保存足迹。" }
        }
    }
    fun verify() {
        scope.launch {
            busy = true
            check = runCatching { book.app.checkBackup(journal) }.getOrNull()
            message = if (check == null) "暂时无法核对备份资料，请稍后重试。" else null
            busy = false
        }
    }
    LaunchedEffect(journal) { if (check?.transfer?.journal != journal) check = null }
    BookList {
        item {
            SectionTitle("同行分享")
            ListRow("接收同行副本", { book.open(Page.Import(false)) }, subtitle = "导入为独立行程")
            if (journal.journeys.isEmpty()) ListRow("先安排一份行程", { book.open(Page.NewTrip(book.selected())) })
        }
        items(journal.journeys, key = { it.id }) { trip ->
            ListRow(trip.title, { book.open(Page.Share(trip.id)) }, subtitle = "选择要分享的内容 · ${trip.days.size} 天")
        }
        item {
            SectionTitle("足迹")
            Notice("导出 ${journal.footprints().size} 条作品机位、日期和状态，包含地点坐标。")
            OutlineButton("导出 GeoJSON 足迹", { footprints.launch("巡礼足迹-${LocalDate.now()}.geojson") },
                Modifier.fillMaxWidth(), enabled = !busy && journal.footprints().isNotEmpty())
            SectionTitle("完整换机备份")
            Notice("备份含私人地点、笔记和带原始信息的照片，请保存在可信位置。离线底图、连接码和服务密钥不随文件迁移。")
            if (busy) InkProgress(Modifier.fillMaxWidth())
            message?.let { Notice(it) }
            check?.let { result ->
                val source = result.transfer
                Notice("${journal.journeys.size} 份行程 · ${source.routes.size} 条已存路线 · ${journal.favorites.size} 个收藏 · ${journal.visits.size} 条记录")
                Notice("${source.photos} 张实拍 · ${source.comparisons} 张对比图 · 合计 ${fileSizeText(result.bytes)}")
                if (!result.ok) {
                    if (result.unreadableTrips > 0) Notice("${result.unreadableTrips} 条已存路线无法读取。", warning = true)
                    if (result.skippedDraft) Notice("当前草稿无法读取。", warning = true)
                    result.missing.forEach { Notice("照片缺失 · $it", warning = true) }
                }
            }
            if (check?.ok == true) InkButton("保存完整备份", { backup.launch("巡礼手帳-私人备份-${LocalDate.now()}.zip") },
                Modifier.fillMaxWidth(), enabled = !busy)
            TextAction(if (check == null) "核对备份内容" else "重新核对", { verify() }, Modifier.fillMaxWidth(), enabled = !busy)
            ListRow("从备份恢复", { if (!busy) book.open(Page.Import(true)) }, subtitle = "保留本机行程，导入的导航会先暂停")
        }
    }
}

@Composable
internal fun SharePage(book: Book, journal: Journal, page: Page.Share) {
    val trip = journal.journeys.find { it.id == page.journeyId } ?: return
    val context = LocalContext.current
    val scope = book.pages.work
    var choices by page::choices
    val visits = remember(journal, trip) { trip.shareableVisits(journal) }
    // Keep choices while looking at a photo. A new share starts on a fresh page with none selected.
    LaunchedEffect(visits) { choices = choices.filterTo(mutableSetOf()) { item ->
        visits.any { it.id == item.visitId && item.kind in it.options() }
    } }
    val payload = remember(journal, trip, choices) { companion(trip, journal, choices) }
    val preview = payload.journal.journeys.single()
    var busy by page::busy
    var feedback by page::feedback
    var pending by page::pending
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val requested = pending
        pending = null
        if (uri != null && requested != null) scope.launch {
            busy = true
            feedback = runCatching {
                withContext(Dispatchers.IO) {
                    val stream = requireNotNull(context.contentResolver.openOutputStream(uri, "w"))
                    stream.use { writeCompanion(context, book.store, requested, it) }
                }
                "已保存同行副本。"
            }.getOrElse { "文件未能保存，请检查照片和目标空间。" }
            busy = false
        }
    }
    fun send() {
        book.scope.launch {
            busy = true
            feedback = runCatching {
                val file = withContext(Dispatchers.IO) {
                    val directory = File(context.cacheDir, "shared-journeys").apply { mkdirs() }
                    directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
                    val out = File(directory, "同行副本-${newId()}.zip")
                    out.outputStream().use { writeCompanion(context, book.store, payload, it) }
                    out
                }
                if (book.active !== page) { file.delete(); return@launch }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".companion", file)
                val request = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                request.clipData = ClipData.newUri(context.contentResolver, "同行副本", uri)
                context.startActivity(Intent.createChooser(request, "选择同行人"))
                null
            }.getOrElse { "无法准备分享，请核对照片后重试。" }
            busy = false
        }
    }
    BookList {
        item {
            SectionTitle("对方会收到 · ${trip.title}")
            preview.days.forEach { day ->
                val sites = (day.stops.map { it.scene.name } + listOfNotNull(day.station?.name)).joinToString(" → ")
                Notice("${day.date} ${day.startsAt} · ${sites.ifEmpty { "无公开地点" }}")
            }
            Notice("提醒 ${payload.tips} · 笔记 ${payload.notes} · 实拍 ${payload.photos} · 对比图 ${payload.comparisons}")
            Notice("出发地、隐藏地点和未勾选的记录不会附上。图片移除定位信息，发送后无法远程收回。")
            if (visits.isNotEmpty()) SectionTitle("逐项选择")
        }
        items(visits, key = { it.id }) { visit ->
            SectionTitle("${visit.date} · ${visit.scene.name}")
            for (kind in visit.options()) {
                val key = Item(visit.id, kind)
                val caption = when (kind) {
                    Attachment.NOTE -> "个人笔记 · ${visit.note}"
                    Attachment.TIP -> "现场提醒 · ${visit.tip} · ${visit.source}"
                    else -> kind.text
                }
                SwitchRow(caption, key in choices, { checked ->
                    if (!busy) choices = if (checked) choices + key else choices - key
                })
                val file = when (kind) {
                    Attachment.PHOTO -> visit.photo
                    Attachment.PAIR -> visit.comparison
                    else -> null
                }
                if (file != null) TextAction("预览${kind.text}", { if (!busy) book.open(Page.Photo(file, kind.text)) })
            }
        }
        item {
            SectionTitle("发送前预览")
            Notice("${preview.days.sumOf { it.sites.size }} 个地点，附加 ${choices.size} 项")
            payload.journal.visits.forEach { entry ->
                Notice(listOfNotNull(entry.date.toString(), entry.scene.name, entry.tip.ifEmpty { null }, entry.source.ifEmpty { null }, entry.note.ifEmpty { null },
                    entry.photo?.let { "实拍照片" }, entry.comparison?.let { "对比图" }).joinToString(" · "))
            }
            if (busy) InkProgress(Modifier.fillMaxWidth())
            feedback?.let { Notice(it) }
            val allowed = !busy && preview.days.any { it.sites.isNotEmpty() }
            ButtonRow {
                OutlineButton("保存副本", { pending = payload; save.launch("巡礼同行-${LocalDate.now()}.zip") }, enabled = allowed)
                InkButton("选择同行人", { send() }, enabled = allowed)
            }
        }
    }
}
