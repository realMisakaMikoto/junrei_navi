package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.withDetails
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.design.*

@Composable
internal fun JournalHeader(title: String, book: Book, dates: (() -> Unit)? = null, back: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = Size.touch), verticalAlignment = Alignment.CenterVertically) {
        if (back != null || book.pages.stack.size > 1) {
            IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "返回", back ?: book::back)
        }
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis, color = LocalAppColors.current.ink)
        if (dates != null) IconAction(Icons.Rounded.DateRange, "选择日期", dates)
        IconAction(Icons.Rounded.Close, "收起手账", book::close, Modifier.testTag(TestTags.SHEET_CLOSE))
    }
}

@Composable
private fun sceneForRow(site: Scene): Scene {
    if (site.personal || site.detailsLoaded && site.point.imageUrl != null && site.work != null) return site
    val book = LocalBook.current ?: return site
    val state by book.discovery.state.collectAsStateWithLifecycle()
    val point = state.pointsById[site.id]
    val subjects = state.data.snapshot?.subjects
    LaunchedEffect(site.id, point?.detailsLoaded) {
        if (!site.detailsLoaded && point?.detailsLoaded == false) {
            book.app.discoveryRepository.ensureSubjectDetails(point.subjectId)
        }
    }
    return remember(site, point, subjects) {
        if (point == null) site else site.withDetails(point, subjects?.find { it.id == point.subjectId })
    }
}

/** The picture, work and frame identify the shot even when several places have the same name. */
@Composable
internal fun SceneRow(
    site: Scene,
    onClick: () -> Unit,
    detail: String? = null,
    number: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val scene = sceneForRow(site)
    val c = LocalAppColors.current
    val small = isLargeText()
    Row(Modifier.fillMaxWidth().heightIn(min = Size.touch).clip(Shapes.row).clickable(onClick = onClick)
        .padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
        Box {
            if (!scene.personal) SceneThumbnail(scene)
            if (number != null) {
                Text(number.toString(), Modifier.background(c.ink, Shapes.badge).padding(horizontal = Space.xs, vertical = 2.dp),
                    color = c.onInk, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (!scene.personal || number != null) Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(scene.name, style = MaterialTheme.typography.bodyLarge, color = c.ink)
            Text(scene.workName ?: if (scene.personal) "自选地点" else "作品信息暂缺",
                style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            val caption = listOfNotNull(scene.badge, detail).joinToString(" · ")
            if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            if (small) trailing?.invoke()
        }
        if (!small) trailing?.invoke()
    }
}
