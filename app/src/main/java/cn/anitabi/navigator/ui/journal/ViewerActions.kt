package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import cn.anitabi.navigator.ui.design.TextAction

/** Remember an ID, not an index. The surrounding shots can refresh while the viewer is open. */
@Composable
internal fun SceneViewer(
    first: Scene, shots: List<Scene>, close: () -> Unit, route: NavigationFrames? = null, onView: (Scene) -> Unit,
) {
    val frames = remember(first, shots) {
        (shots + first).filter { it.point.imageUrl != null }.distinctBy { it.id }
    }
    var selected by rememberSaveable(first.id) { mutableStateOf(first.id) }
    val position = frames.indexOfFirst { it.id == selected }.coerceAtLeast(0)
    val current = frames.getOrNull(position) ?: return
    val details = {
        close()
        if (current.id != first.id) onView(current)
    }
    DiscoveryImageViewer(
        current.point.imageUrl.orEmpty(), current.name, position, frames.size,
        onSelect = { frames.getOrNull(it)?.let { frame -> selected = frame.id } },
        actions = { ViewerActions(current, details, route) }, onClose = details,
    )
}

/** The viewer owns the current frame, including when multiple frames share one image URL. */
@Composable
internal fun ViewerActions(scene: Scene, details: () -> Unit, route: NavigationFrames? = null) {
    val book = LocalBook.current
    Text(listOfNotNull(route?.label(scene), scene.badge, scene.name, scene.workName).joinToString(" · "),
        color = Color.White, maxLines = if (route == null) 2 else 3, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = Space.m, end = Space.m, top = Space.s))
    FlowRow(Modifier.fillMaxWidth().padding(Space.s), horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        TextAction("查看机位", details, color = Color.White, icon = Icons.Rounded.Place)
        if (book != null) {
            val journal by book.store.state.collectAsStateWithLifecycle()
            val favorite = journal.favorites.any { it.scene.id == scene.id }
            if (!scene.personal) TextAction(if (favorite) "取消收藏" else "收藏", {
                book.edit { it.favorite(scene, if (favorite) null else true) }
            }, color = Color.White, icon = if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder)
            TextAction("加入行程", {
                val day = (book.active as? Page.View)?.day
                details()
                book.requestAssignment(scene, day)
            }, color = Color.White, icon = Icons.Rounded.Route)
        }
    }
}
