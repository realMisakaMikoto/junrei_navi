package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.EmptyNote
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.hasEpisodes
import cn.anitabi.navigator.ui.home.isLoadingDetailsOf
import cn.anitabi.navigator.ui.home.spotTiming
import cn.anitabi.navigator.ui.home.subjectGroups
import cn.anitabi.navigator.ui.home.unselectedPoints
import cn.anitabi.navigator.ui.home.workLine

internal fun workLayer(ctx: LayerContext, subjectId: Long): LayerSlots {
    val subject = ctx.subjects[subjectId]
    val points = subject?.pointIds?.mapNotNull(ctx.discovery.pointsById::get).orEmpty()
    val remaining = points.count { it.id !in ctx.selectedIds }
    return ctx.slotsWithButtons(
        header = {
            ActionHeader(
                title = subject?.name ?: ctx.missingTitle,
                subtitle = subject?.let(::workLine),
                onClose = ctx.actions.onBack,
                color = subject?.let { workColor(it.color, subjectId) },
                // Without a map on screen there is nothing the places could be framed on.
                action = if (points.isEmpty() || ctx.discovery.listMode) null else {
                    { TextAction(WorkCopy.ALL_POINTS, { ctx.actions.onFitSubject(subjectId) }, Modifier.testTag(TestTags.WORK_ALL_POINTS)) }
                },
            )
        },
        buttons = if (points.isEmpty()) null else {
            { WorkActions(ctx, subjectId, remaining) }
        },
        body = { buttons -> WorkBody(ctx, subjectId, points, buttons) },
    )
}

/** Keeping the work on the map, and adding its places to the trip. */
@Composable
private fun WorkActions(ctx: LayerContext, subjectId: Long, remaining: Int) {
    val pinned = subjectId in ctx.discovery.scope.pinnedIds
    val isPinMeant = hasSettledOn(pinned)
    ButtonRow {
        OutlineButton(
            if (pinned) ScopeCopy.UNPIN else ScopeCopy.PIN,
            onClick = { if (isPinMeant) ctx.actions.onSetPinned(listOf(subjectId), !pinned) },
            modifier = Modifier.testTag(TestTags.WORK_PIN),
        )
        AllPlacesButton(ctx, subjectId, remaining, ctx.actions.onAddAll)
    }
}

/**
 * Adds every place of a work that is not in the trip yet, and takes them all out again once none
 * is missing: the button that filled the trip is also the way back.
 */
@Composable
private fun AllPlacesButton(ctx: LayerContext, subjectId: Long, remaining: Int, onAdd: (Long) -> Int, modifier: Modifier = Modifier) {
    val tagged = modifier.testTag(TestTags.WORK_ADD_ALL)
    val adds = remaining > 0
    val isMeant = hasSettledOn(adds)
    val tell = { count: Int, words: (Int) -> String -> if (count > 0) ctx.toast(words(count)) }
    if (adds) {
        InkButton(WorkCopy.ADD_ALL, { if (isMeant) tell(onAdd(subjectId), WorkCopy::addedAll) }, tagged)
    } else {
        OutlineButton(WorkCopy.REMOVE_ALL, { if (isMeant) tell(ctx.actions.onRemoveAll(subjectId), WorkCopy::removedAll) }, tagged)
    }
}

@Composable
private fun WorkBody(ctx: LayerContext, subjectId: Long, points: List<DiscoveryPoint>, buttons: LayerButtons?) {
    val d = ctx.discovery
    val actions = ctx.actions
    val subject = ctx.subjects[subjectId]
    val color = workColor(subject?.color, subjectId)
    val episodes = remember(points) { hasEpisodes(points) }
    val byEpisode = d.groupByEpisode && episodes
    val groups = remember(points, byEpisode) { subjectGroups(points, byEpisode, WorkCopy.UNGROUPED, CommonCopy::episode) }
    var folded by rememberSaveable(subjectId) { mutableStateOf(listOf<String>()) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    val arePinned = hasRoomForPinnedHeadings(listState)
    val detailsMissing = points.any { !it.detailsLoaded }
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        if (subject == null) {
            missingRow(ctx)
            return@LazyColumn
        }
        buttonsRow(buttons)
        if (points.isEmpty()) item(key = "empty") { EmptyNote(WorkCopy.NO_POINTS, rowMotion()) }
        seriesSections(ctx, subjectId)
        if (episodes) item(key = "mode") {
            Segmented(listOf(WorkCopy.BY_GROUP, WorkCopy.BY_EPISODE), if (byEpisode) 1 else 0, { actions.onGroupByEpisode(it == 1) }, rowMotion())
        }
        if (detailsMissing) item(key = "details") {
            if (d.data.isLoadingDetailsOf(subjectId)) Notice(CommonCopy.LOADING, rowMotion())
            else NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, { actions.onRetryDetails(subjectId) }, rowMotion())
        }
        val fold = { group: String, heading: Any ->
            folded = if (group in folded) folded - group else folded + group
            listState.holdAtTop(heading)
        }
        placeGroups(groups, prefix = "$byEpisode", folded, arePinned, fold) { point ->
            SpotRow(
                id = point.id,
                title = point.displayName,
                subtitle = spotTiming(point),
                imageUrl = point.imageUrl,
                selected = point.id in ctx.selectedIds,
                color = color,
                onOpen = { actions.onPoint(point.id, false) },
                onToggle = { actions.onTogglePoint(point) },
                modifier = rowMotion(),
            )
        }
    }
}

internal fun remoteWorkLayer(ctx: LayerContext, subjectId: Long): LayerSlots {
    val work = ctx.ui.selection.remoteWorks[subjectId]
    val points = work?.data?.points.orEmpty()
    val remaining = unselectedPoints(points, subjectId, ctx.selectedIds).size
    return ctx.slotsWithButtons(
        header = {
            SheetHeader(
                title = work?.anime?.let { it.nameCn ?: it.name } ?: WorkCopy.COULD_NOT_LOAD,
                subtitle = work?.data?.let { CommonCopy.points(it.points.size) },
                closeLabel = CommonCopy.CLOSE,
                onClose = ctx.actions.onBack,
            )
        },
        buttons = if (points.isEmpty()) null else {
            { AllPlacesButton(ctx, subjectId, remaining, ctx.actions.onAddAllRemote, Modifier.fillMaxWidth()) }
        },
        body = { buttons -> RemoteWorkBody(ctx, subjectId, buttons) },
    )
}

@Composable
private fun RemoteWorkBody(ctx: LayerContext, subjectId: Long, buttons: LayerButtons?) {
    val d = ctx.discovery
    val actions = ctx.actions
    val work = ctx.ui.selection.remoteWorks[subjectId]
    val points = work?.data?.points.orEmpty()
    val color = workColor(null, subjectId)
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        buttonsRow(buttons)
        // Most works found on Bangumi have no places, and nothing is in the list of those.
        if (points.isNotEmpty()) item(key = "list-only") { Notice(WorkCopy.LIST_ONLY, rowMotion()) }
        when {
            work == null -> item(key = "status") { Notice(WorkCopy.COULD_NOT_LOAD, rowMotion(), warning = true) }
            work.loading && points.isEmpty() -> item(key = "status") { Notice(CommonCopy.LOADING, rowMotion()) }
            work.failed || work.data == null -> item(key = "status") {
                NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, { actions.onRetryRemote(work.anime) }, rowMotion(), warning = true)
            }
            points.isEmpty() -> item(key = "status") { EmptyNote(WorkCopy.NO_POINTS, rowMotion()) }
            else -> items(points, key = { it.id }) { point ->
                val id = "$subjectId::${point.id}"
                val isMeant = hasSettledOn(id in ctx.selectedIds)
                val toggle = { actions.onToggleRemotePoint(work.anime, point) }
                SpotRow(
                    id = id,
                    title = point.name,
                    subtitle = null,
                    imageUrl = point.imageUrl,
                    selected = id in ctx.selectedIds,
                    color = color,
                    // The place is not on the map, so there is nothing to open. The plus rests by itself.
                    onOpen = { if (isMeant) toggle() },
                    onToggle = toggle,
                    modifier = rowMotion(),
                )
            }
        }
    }
}
