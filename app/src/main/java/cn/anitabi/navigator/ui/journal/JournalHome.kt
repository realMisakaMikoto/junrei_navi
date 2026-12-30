package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.ui.design.*

/** The cover of a text-only entry still links to the photograph's own record. */
internal fun Journal.highlights(): Pair<DiaryEntry?, DiaryEntry?> {
    val personal = entries().filterNot { it.shared }
    val latest = personal.firstOrNull { it.text.isNotBlank() }
    return (latest?.takeIf { it.photo != null } ?: personal.firstOrNull { it.photo != null }) to latest
}

@Composable
private fun EntryStamp(entry: DiaryEntry, prefix: String) {
    Text(listOfNotNull(prefix, entry.stamp, entry.scene?.name).joinToString(" · "), color = LocalAppColors.current.inkMuted,
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun LatestEntry(book: Book, photo: DiaryEntry?, note: DiaryEntry?) {
    val c = LocalAppColors.current
    Column(Modifier.fillMaxWidth().clip(Shapes.card).background(c.surface)) {
        if (photo?.photo != null) {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { photo.open(book) }
                .testTag("journal_latest_photo")) {
                JournalPhoto(book, photo.photo, "查看实拍记录", Modifier.fillMaxWidth().aspectRatio(2.1f))
                if (photo != note) Box(Modifier.padding(horizontal = Space.l, vertical = Space.s)) {
                    EntryStamp(photo, "最近实拍")
                }
            }
        }
        if (note != null) {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { note.open(book) }
                .testTag("journal_latest_note").padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                EntryStamp(note, "最新手记")
                Text(note.text, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 4,
                    overflow = TextOverflow.Ellipsis)
            }
        } else if (photo == null) {
            Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text("写下第一篇手记", style = MaterialTheme.typography.titleLarge, color = c.ink)
                Text("记一句路上的见闻，或从相册选一张照片", style = MaterialTheme.typography.bodyLarge, color = c.inkMuted)
            }
        }
    }
}

@Composable
private fun QuickActions(book: Book) {
    val c = LocalAppColors.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = isLargeText() || maxWidth < 300.dp
        @Composable fun RowScope.action(label: String, icon: ImageVector, tag: String, open: () -> Page) {
            val tile = Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp).clip(Shapes.row)
                .background(c.surface).border(1.dp, c.actionOutline, Shapes.row)
                .clickable(role = Role.Button) { book.open(open()) }.testTag(tag)
                .padding(horizontal = Space.xs, vertical = Space.m)
            val content = @Composable {
                Icon(icon, null, Modifier.size(28.dp), tint = c.ink)
                ControlLabel(label, c.ink, MaterialTheme.typography.titleMedium)
            }
            if (stacked) {
                Column(tile, horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.xs, Alignment.CenterVertically)) { content() }
            } else {
                Row(tile, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally)) { content() }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                action("记一笔", Icons.Rounded.Edit, "journal_record") { Page.Note() }
                action("对照拍摄", Icons.Rounded.CameraAlt, "journal_camera") { Page.Record() }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                action("相册", Icons.Rounded.PhotoLibrary, "journal_album") { Page.Album() }
                action("足迹", Icons.Rounded.Flag, "journal_footprints") { Page.Footprints() }
            }
        }
    }
}

@Composable
internal fun LibraryPage(book: Book, journal: Journal) {
    val (photo, note) = remember(journal.notes, journal.visits) { journal.highlights() }
    val downloads by book.app.offlineLibrary.checks.collectAsStateWithLifecycle()
    val c = LocalAppColors.current
    BookList {
        item { LatestEntry(book, photo, note) }
        item { Spacer(Modifier.height(Space.m)); QuickActions(book) }
        item {
            Spacer(Modifier.height(Space.m))
            Column(Modifier.fillMaxWidth().clip(Shapes.card).background(c.surface).padding(horizontal = Space.l)) {
                ListRow("离线地图与资料", { book.open(Page.Offline(book.selected())) }, Modifier.testTag("journal_offline"),
                    subtitle = if (downloads.isEmpty()) "下载目的地街道和参考图" else "已准备 ${downloads.count { it.prepared }} / ${downloads.size} 份",
                    leading = { Icon(Icons.Rounded.Download, null, tint = c.ink) })
                ListRow("私人分享与备份", { book.open(Page.Files()) }, Modifier.testTag("journal_backup"),
                    subtitle = "同行副本、足迹和换机恢复",
                    leading = { Icon(Icons.Rounded.Shield, null, tint = c.ink) })
            }
        }
        downloads.filter { it.prepared }.maxByOrNull { it.bundle.updated }?.let { last ->
            item { ListRow("打开已下载街区", { book.openBundle(last.bundle) }, subtitle = last.bundle.name) }
        }
    }
}
