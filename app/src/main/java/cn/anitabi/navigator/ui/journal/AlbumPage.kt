package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.ui.design.*
import cn.anitabi.navigator.ui.discovery.DiscoveryImage

@Composable
internal fun AlbumPage(book: Book, journal: Journal, page: Page.Album) {
    val albums = remember(journal.visits, journal.notes) { journal.entries().photoAlbums() }
    val work = page.work
    if (work == null) {
        val covers = albums.keys.filter { it != TRAVEL_ALBUM }
        BookList {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("作品相簿", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        color = LocalAppColors.current.ink)
                    PhotoPicker(book, page, page.attachment)
                }
                if (page.attachment.busy) Notice("正在添加照片…")
                if (covers.isEmpty()) Notice("为镜头拍照或配图后，实拍会按作品收进相簿。")
            }
            items(covers, key = { it }) { id ->
                val photos = albums.getValue(id)
                val cover = photos.first()
                ListRow(cover.scene?.workName ?: "作品 $id", { book.open(Page.Album(id)) },
                    Modifier.testTag("journal_album_$id"), subtitle = "${photos.size} 张实拍 · ${cover.date}",
                    leading = { Cover(book, cover) })
            }
            item {
                val loose = albums[TRAVEL_ALBUM].orEmpty()
                SectionTitle("未关联作品")
                ListRow("旅途随拍", { book.open(Page.Album(TRAVEL_ALBUM)) },
                    Modifier.testTag("journal_album_travel"), subtitle = "${loose.size} 张实拍",
                    leading = { Cover(book, loose.firstOrNull()) })
                Notice("直接添加的照片会放进「旅途随拍」，打开照片后还可以补写手记、关联镜头。")
            }
        }
        return
    }
    val photos = albums[work].orEmpty()
    BoxWithConstraints {
        val columns = if (maxWidth < 288.dp || LocalDensity.current.fontScale > 1.3f) 1 else 2
        val rows = remember(photos, columns) { photos.chunked(columns) }
        BookList {
            item {
                val title = photos.firstOrNull()?.scene?.workName ?: if (work == TRAVEL_ALBUM) "旅途随拍" else "作品相簿"
                SectionTitle("$title · ${photos.size} 张")
                if (photos.isEmpty()) Notice("这里还没有照片。")
                else if (work != TRAVEL_ALBUM) Notice("上方是动画参考图，下方是实拍。点开查看原照和手记。")
            }
            items(rows, key = { it.first().id }) { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                    row.forEach { entry -> AlbumTile(book, entry, Modifier.weight(1f)) }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Cover(book: Book, entry: DiaryEntry?) {
    val tile = Modifier.size(88.dp, 72.dp).clip(Shapes.card)
    val file = entry?.photo
    if (file == null) {
        Box(tile.background(LocalAppColors.current.surfaceMuted), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PhotoLibrary, null, tint = LocalAppColors.current.inkMuted)
        }
    } else JournalPhoto(book, file, "相簿封面", tile)
}

@Composable
private fun AlbumTile(book: Book, entry: DiaryEntry, modifier: Modifier) {
    val c = LocalAppColors.current
    val scene = entry.scene
    Column(modifier.clip(Shapes.card).background(c.surfaceMuted).testTag("journal_photo_${entry.id}")
        .clickable { entry.open(book) }) {
        val photo = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        if (scene != null && scene.isScene) {
            val url = scene.point.imageUrl
            if (url != null) {
                DiscoveryImage(url, AnitabiImageVariant.THUMBNAIL, photo, description = "动画参考图", compact = true)
            } else Box(photo, contentAlignment = Alignment.Center) {
                Text("暂无参考图", style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            }
            Spacer(Modifier.height(Space.xxs))
        }
        JournalPhoto(book, requireNotNull(entry.photo), "实拍照片", photo)
        Column(Modifier.padding(Space.s)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, color = c.ink, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            scene?.badge?.let { Text(it, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium) }
            Text(entry.stamp, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
