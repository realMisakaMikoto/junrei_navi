package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.design.AddToggle
import cn.anitabi.navigator.ui.design.EmptyNote
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.design.takingNoTapAtFirst
import cn.anitabi.navigator.ui.home.HomeDataStatus
import cn.anitabi.navigator.ui.home.homeDataStatus
import cn.anitabi.navigator.ui.home.shownRows
import cn.anitabi.navigator.ui.home.workLine

/** Chooses the works that stay on the map. */
internal fun shownLayer(ctx: LayerContext) = LayerSlots(
    header = {
        SheetHeader(
            title = ScopeCopy.TITLE,
            closeLabel = CommonCopy.CLOSE,
            onClose = ctx.actions.onBack,
            actions = {
                if (ctx.discovery.scope.pinnedIds.isNotEmpty()) {
                    // An open work under this layer still limits the map when no work is pinned any more.
                    val label = if (ctx.discovery.scope.openId == null) ScopeCopy.SHOW_ALL else ScopeCopy.UNPIN
                    TextAction(label, ctx.actions.onClearPins, Modifier.testTag(TestTags.SCOPE_CLEAR))
                }
            },
        )
    },
    body = { ShownBody(ctx) },
)

@Composable
private fun ShownBody(ctx: LayerContext) {
    val d = ctx.discovery
    // Before the map has loaded nobody knows where it stands, and so not which works are around.
    val isMapThere = d.camera != null || d.mapFailed
    // The works around are those of where the map has come to rest. A drag folds the card, but beside
    // the map it stays open, and so it does on the way to where the user is. Below the map the camera
    // alone tells nothing: it looks at another place whenever the card gets higher or lower.
    val area = d.camera.takeIf { ctx.isBeside }
    val isMoving = d.cameraCommand != null
    // Choosing a work changes its check, never the row under the finger.
    val rows = remember(ctx.subjects, isMapThere, area, isMoving) { shownRows(d, ctx.subjects) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, ctx.actions.onPanelPresentation)
    // It comes up where the menu that opened it was, and the menu's taps are not the card's to know.
    val list = Modifier.fillMaxSize().takingNoTapAtFirst().testTag(TestTags.SHEET_LIST)
    LazyColumn(list, state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        when {
            // Without the places no work is known, wherever the map is moved to.
            !d.data.indexAvailable -> dataStatus(homeDataStatus(d.data), ctx.actions.onRefresh)
            rows.isEmpty && !isMapThere -> dataStatus(HomeDataStatus.LOADING, ctx.actions.onRefresh)
            rows.isEmpty -> item(key = "empty") { EmptyNote(ScopeCopy.EMPTY, rowMotion()) }
        }
        val stillPinned = rows.pinned.any { it.id in d.scope.pinnedIds }
        workGroup(ctx, if (stillPinned) ScopeCopy.PINNED else ScopeCopy.UNPINNED, rows.pinned)
        workGroup(ctx, HomeCopy.AREA, rows.area)
        workGroup(ctx, HomeCopy.RECENT, rows.recent)
    }
}

private fun LazyListScope.workGroup(ctx: LayerContext, title: String, works: List<DiscoverySubject>) {
    if (works.isEmpty()) return
    item(key = "title:$title") { SectionTitle(title, rowMotion()) }
    items(works, key = { it.id }) { work ->
        val pinned = work.id in ctx.discovery.scope.pinnedIds
        ListRow(
            title = work.name,
            subtitle = workLine(work, work.id in ctx.discovery.data.snapshot?.currentSubjectIds.orEmpty()),
            onClick = { ctx.actions.onSubject(work.id) },
            leading = { Thumb(work.anime.imageUrl) },
            trailing = {
                AddToggle(pinned, workColor(work.color, work.id), ScopeCopy.PIN, { ctx.actions.onSetPinned(listOf(work.id), !pinned) })
            },
            modifier = rowMotion().testTag(TestTags.shownRow(work.id)),
        )
    }
}
