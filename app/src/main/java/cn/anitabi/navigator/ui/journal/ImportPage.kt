package cn.anitabi.navigator.ui.journal

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.anitabi.navigator.data.journal.readIncoming
import cn.anitabi.navigator.data.offline.fileSizeText
import cn.anitabi.navigator.ui.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun ImportPage(book: Book, page: Page.Import) {
    val context = LocalContext.current.applicationContext
    val scope = book.pages.work
    var staged by page::staged
    var message by page::message
    var busy by page::busy
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            message = null
            staged?.let { old -> scope.launch(Dispatchers.IO) { old.discard() } }
            staged = null
            val read = runCatching { readIncoming(context, uri, page.backup) }.getOrElse {
                message = "文件类型不符、资料不完整或手机空间不足。本机记录未改动。"
                null
            }
            if (page in book.pages.stack) staged = read
            else if (read != null) scope.launch(Dispatchers.IO) { read.discard() }
            busy = false
        }
    }
    BookList {
        item {
            Notice(if (page.backup) "选择手帳生成的私人备份。先核对内容，确认后再恢复。"
                else "选择对方发来的同行副本。新行程与本机原有安排分开保存。")
            if (busy) InkProgress(Modifier.fillMaxWidth())
            OutlineButton("选择文件", { open.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
                Modifier.fillMaxWidth(), enabled = !busy)
            message?.let { Notice(it) }
            val incoming = staged
            if (incoming != null) {
                val transfer = incoming.payload
                val bookData = transfer.journal
                SectionTitle("导入前核对")
                bookData.journeys.forEach { Notice("${it.title} · ${it.summary()}") }
                Notice("${transfer.routes.size} 条已存路线 · ${bookData.favorites.size} 个收藏 · ${bookData.recordCount} 条记录")
                Notice("${transfer.photos} 张实拍 · ${transfer.comparisons} 张对比图 · ${fileSizeText(transfer.size)}")
                if (transfer.routes.isNotEmpty()) Notice("已存路线保留地点顺序和到访进度，新路线需联网查询。")
                InkButton(if (page.backup) "确认恢复" else "导入独立副本", {
                    busy = true
                    staged = null
                    scope.launch {
                        message = runCatching {
                            incoming.applyTo(book.store, book.app.tourRepository)
                            "已导入，可在手帳中查看。"
                        }.getOrElse { "导入失败，原有行程保留。请检查剩余空间。" }
                        busy = false
                    }
                }, Modifier.fillMaxWidth(), enabled = !busy)
            }
        }
    }
}
