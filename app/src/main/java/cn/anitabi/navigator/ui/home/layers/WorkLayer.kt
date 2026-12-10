package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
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
                actions = {
                    if (points.isNotEmpty()) TextAction(WorkCopy.ALL_POINTS, { ctx.actions.onFitSubject(subjectId) }, Modifier.testTag(TestTags.WORK_ALL_POINTS))
                },
            )
        },
        body = { WorkBody(ctx, subjectId, points) },
        footer = if (points.isEmpty()) null else {
            {
                InkButton(
                    WorkCopy.ADD_ALL,
                    onClick = { ctx.actions.onAddAll(subjectId).takeIf { it > 0 }?.let { ctx.toast(WorkCopy.addedAll(it)) } },
                    enabled = remaining > 0,
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.WORK_ADD_ALL),
                )
            }
        },
    )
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
        if (points.isEmpty()) item(key = "empty") { Notice(WorkCopy.NO_POINTS) }
        if (episodes) item(key = "mode") {
            Segmented(listOf(WorkCopy.BY_GROUP, WorkCopy.BY_EPISODE), if (byEpisode) 1 else 0, { actions.onGroupByEpisode(it == 1) })
        }
        if (detailsMissing) item(key = "details") {
            if (subjectId in d.data.loadingSubjectIds) Notice(CommonCopy.LOADING)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Notice(WorkCopy.COULD_NOT_LOAD, Modifier.weight(1f))
                TextAction(CommonCopy.RETRY, { actions.onRetryDetails(subjectId) })
            }
        }
        groups.forEach { (name, entries) ->
            val key = "$byEpisode:$name"
            val isCollapsed = key in collapsed
            // A single group needs no heading to fold.
            if (groups.size > 1) item(key = "group:$key") {
                GroupHeading(
                    text = "$name · ${entries.size}",
                    onClick = { collapsed = if (isCollapsed) collapsed - key else collapsed + key },
                    trailing = { Icon(if (isCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess, null, tint = LocalAppColors.current.inkFaint) },
                    modifier = Modifier.semantics { stateDescription = if (isCollapsed) CommonCopy.FOLDED else CommonCopy.UNFOLDED },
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
                )
            }
        }
    }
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
            {
                InkButton(
                    WorkCopy.ADD_ALL,
                    onClick = { ctx.actions.onAddAllRemote(subjectId).takeIf { it > 0 }?.let { ctx.toast(WorkCopy.addedAll(it)) } },
                    enabled = remaining > 0,
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.WORK_ADD_ALL),
                )
            }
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
            work == null -> item(key = "status") { Notice(WorkCopy.COULD_NOT_LOAD, warning = true) }
            work.loading -> item(key = "status") { Notice(CommonCopy.LOADING) }
            work.failed || work.data == null -> item(key = "status") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Notice(WorkCopy.COULD_NOT_LOAD, Modifier.weight(1f), warning = true)
                    TextAction(CommonCopy.RETRY, { actions.onRetryRemote(work.anime) })
                }
            }
            work.data.points.isEmpty() -> item(key = "status") { Notice(WorkCopy.NO_POINTS) }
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
                )
            }
        }
    }
}
