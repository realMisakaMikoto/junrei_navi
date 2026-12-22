package cn.anitabi.navigator.ui.home.layers

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.EmptyNote
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.episodeNumber
import cn.anitabi.navigator.ui.home.hasEpisodes
import cn.anitabi.navigator.ui.home.subjectGroups
import cn.anitabi.navigator.ui.home.unselectedPoints

internal fun workLayer(ctx: LayerContext, subjectId: Long): LayerSlots {
    val subject = ctx.subjects[subjectId]
    val points = subject?.pointIds?.mapNotNull(ctx.discovery.pointsById::get).orEmpty()
    val remaining = points.count { it.id !in ctx.selectedIds }
    return LayerSlots(
        header = {
            SheetHeader(
                title = subject?.name ?: WorkCopy.COULD_NOT_LOAD,
                subtitle = subject?.let { listOfNotNull(it.city, CommonCopy.points(points.size)).joinToString(" · ") },
                closeLabel = CommonCopy.CLOSE,
                onClose = ctx.actions.onBack,
                color = subject?.let { workColor(it.color, subjectId) },
                actions = {
                    if (points.isNotEmpty()) TextAction(WorkCopy.ALL_POINTS, { ctx.actions.onFitSubject(subjectId) }, Modifier.testTag(TestTags.WORK_ALL_POINTS))
                },
            )
        },
        body = { WorkBody(ctx, subjectId, points) },
        footer = if (points.isEmpty()) null else {
            { WorkActions(ctx, subjectId, remaining) }
        },
    )
}

/** Keeping the work on the map, and adding its places to the trip. */
@Composable
private fun WorkActions(ctx: LayerContext, subjectId: Long, remaining: Int) {
    val pinned = subjectId in ctx.discovery.scope.pinnedIds
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        OutlineButton(
            if (pinned) ScopeCopy.UNPIN else ScopeCopy.PIN,
            onClick = { ctx.actions.onSetPinned(listOf(subjectId), !pinned) },
            modifier = Modifier.weight(1f).testTag(TestTags.WORK_PIN),
        )
        AllPlacesButton(ctx, subjectId, remaining, ctx.actions.onAddAll, Modifier.weight(1f))
    }
}

/**
 * Adds every place of a work that is not in the trip yet, and takes them all out again once none
 * is missing: the button that filled the trip is also the way back.
 */
@Composable
private fun AllPlacesButton(ctx: LayerContext, subjectId: Long, remaining: Int, onAdd: (Long) -> Int, modifier: Modifier = Modifier) {
    val tagged = modifier.testTag(TestTags.WORK_ADD_ALL)
    if (remaining > 0) {
        InkButton(WorkCopy.ADD_ALL, { onAdd(subjectId).takeIf { it > 0 }?.let { ctx.toast(WorkCopy.addedAll(it)) } }, tagged)
    } else {
        OutlineButton(WorkCopy.REMOVE_ALL, { ctx.actions.onRemoveAll(subjectId).takeIf { it > 0 }?.let { ctx.toast(WorkCopy.removedAll(it)) } }, tagged)
    }
}

@Composable
private fun WorkBody(ctx: LayerContext, subjectId: Long, points: List<DiscoveryPoint>) {
    val d = ctx.discovery
    val actions = ctx.actions
    val subject = ctx.subjects[subjectId]
    val color = workColor(subject?.color, subjectId)
    val episodes = remember(points) { hasEpisodes(points) }
    val byEpisode = d.groupByEpisode && episodes
    val groups = remember(points, byEpisode) { subjectGroups(points, byEpisode, WorkCopy.UNGROUPED, CommonCopy::episode) }
    var collapsed by rememberSaveable(subjectId) { mutableStateOf(listOf<String>()) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    val detailsMissing = points.any { !it.detailsLoaded }
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        if (subject == null) {
            item(key = "missing") { Notice(WorkCopy.COULD_NOT_LOAD, warning = true) }
            return@LazyColumn
        }
        if (points.isEmpty()) item(key = "empty") { EmptyNote(WorkCopy.NO_POINTS, rowMotion()) }
        seriesSections(ctx, subjectId)
        if (episodes) item(key = "mode") {
            Segmented(listOf(WorkCopy.BY_GROUP, WorkCopy.BY_EPISODE), if (byEpisode) 1 else 0, { actions.onGroupByEpisode(it == 1) }, rowMotion())
        }
        if (detailsMissing) item(key = "details") {
            if (subjectId in d.data.loadingSubjectIds) Notice(CommonCopy.LOADING, rowMotion())
            else NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, { actions.onRetryDetails(subjectId) }, rowMotion())
        }
        groups.forEach { (name, entries) ->
            val key = "$byEpisode:$name"
            val isCollapsed = key in collapsed
            // A single group needs no heading to fold.
            if (groups.size > 1) item(key = "group:$key") {
                GroupHeading(
                    text = "$name · ${entries.size}",
                    onClick = { collapsed = if (isCollapsed) collapsed - key else collapsed + key },
                    trailing = { FoldArrow(isCollapsed) },
                    modifier = rowMotion().semantics { stateDescription = if (isCollapsed) CommonCopy.FOLDED else CommonCopy.UNFOLDED },
                )
            }
            if (!isCollapsed) items(entries, key = { it.id }) { point ->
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
}

/** The arrow of a group that folds: it turns half a circle instead of being swapped for another. */
@Composable
private fun FoldArrow(folded: Boolean) {
    val turn by animateFloatAsState(if (folded) 0f else 180f, Motion.control(), label = "fold")
    Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = LocalAppColors.current.inkFaint, modifier = Modifier.rotate(turn))
}

/** "第 3 话 · 08:12" when the data has it. */
internal fun spotTiming(point: DiscoveryPoint): String? = listOfNotNull(
    episodeNumber(point.episode)?.let(CommonCopy::episode),
    point.timecodeSeconds?.let { CommonCopy.timecode(it.toInt()) },
).joinToString(" · ").ifBlank { null }

internal fun remoteWorkLayer(ctx: LayerContext, subjectId: Long): LayerSlots {
    val work = ctx.ui.selection.remoteWorks[subjectId]
    val points = work?.data?.points.orEmpty()
    val remaining = unselectedPoints(points, subjectId, ctx.selectedIds).size
    return LayerSlots(
        header = {
            SheetHeader(
                title = work?.anime?.let { it.nameCn ?: it.name } ?: WorkCopy.COULD_NOT_LOAD,
                subtitle = work?.data?.let { CommonCopy.points(it.points.size) },
                closeLabel = CommonCopy.CLOSE,
                onClose = ctx.actions.onBack,
            )
        },
        body = { RemoteWorkBody(ctx, subjectId) },
        footer = if (points.isEmpty()) null else {
            { AllPlacesButton(ctx, subjectId, remaining, ctx.actions.onAddAllRemote, Modifier.fillMaxWidth()) }
        },
    )
}

@Composable
private fun RemoteWorkBody(ctx: LayerContext, subjectId: Long) {
    val d = ctx.discovery
    val actions = ctx.actions
    val work = ctx.ui.selection.remoteWorks[subjectId]
    val color = workColor(null, subjectId)
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        item(key = "list-only") { Notice(WorkCopy.LIST_ONLY) }
        when {
            work == null -> item(key = "status") { Notice(WorkCopy.COULD_NOT_LOAD, rowMotion(), warning = true) }
            work.loading -> item(key = "status") { Notice(CommonCopy.LOADING, rowMotion()) }
            work.failed || work.data == null -> item(key = "status") {
                NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, { actions.onRetryRemote(work.anime) }, rowMotion(), warning = true)
            }
            work.data.points.isEmpty() -> item(key = "status") { EmptyNote(WorkCopy.NO_POINTS, rowMotion()) }
            else -> items(work.data.points, key = { it.id }) { point ->
                val id = "$subjectId::${point.id}"
                val toggle = { actions.onToggleRemotePoint(work.anime, point) }
                SpotRow(
                    id = id,
                    title = point.name,
                    subtitle = null,
                    imageUrl = point.imageUrl,
                    selected = id in ctx.selectedIds,
                    color = color,
                    onOpen = toggle,
                    onToggle = toggle,
                    modifier = rowMotion(),
                )
            }
        }
    }
}
