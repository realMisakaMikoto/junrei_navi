package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.ChipRow
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.WorkChip
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import cn.anitabi.navigator.ui.home.episodeNumber

internal fun pointLayer(ctx: LayerContext, pointId: String): LayerSlots {
    val point = ctx.discovery.pointsById[pointId]
    val selected = pointId in ctx.selectedIds
    return LayerSlots(
        header = {
            SheetHeader(
                title = point?.displayName ?: PointCopy.UNNAMED,
                closeLabel = CommonCopy.CLOSE,
                onClose = ctx.actions.onBack,
            )
        },
        body = { PointBody(ctx, point) },
        footer = point?.let {
            {
                val modifier = Modifier.fillMaxWidth().testTag(TestTags.DISCOVERY_POINT_SELECT)
                val toggle = { ctx.actions.onTogglePoint(point) }
                if (selected) OutlineButton(PointCopy.ADDED, toggle, modifier, icon = Icons.Rounded.Check)
                else InkButton(PointCopy.ADD, toggle, modifier, icon = Icons.Rounded.Add)
            }
        },
    )
}

@Composable
private fun PointBody(ctx: LayerContext, point: DiscoveryPoint?) {
    val d = ctx.discovery
    val actions = ctx.actions
    val c = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    var viewer by rememberSaveable(point?.id) { mutableStateOf(false) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        if (point == null) {
            item(key = "missing") { Notice(WorkCopy.COULD_NOT_LOAD, warning = true) }
            return@LazyColumn
        }
        val subject = ctx.subjects[point.subjectId]
        item(key = "screenshot") {
            if (point.imageUrl != null) {
                val badge = CommonCopy.episodeBadge(episodeNumber(point.episode), point.timecodeSeconds?.toInt())
                Screenshot(point.imageUrl, badge, point.displayName, onClick = { viewer = true })
            } else {
                Notice(PointCopy.NO_IMAGE)
            }
        }
        if (subject != null) item(key = "work") {
            ChipRow(Modifier.padding(top = Space.m)) {
                WorkChip(subject.name, workColor(subject.color, subject.id), { actions.onSubject(subject.id) }, Modifier.testTag(TestTags.workChip(subject.id)))
            }
        }
        if (!point.detailsLoaded) item(key = "details") {
            if (point.subjectId in d.data.loadingSubjectIds) Notice(CommonCopy.LOADING)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Notice(WorkCopy.COULD_NOT_LOAD, Modifier.weight(1f))
                TextAction(CommonCopy.RETRY, { actions.onRetryDetails(point.subjectId) })
            }
        }
        point.description?.takeIf(String::isNotBlank)?.let { text ->
            item(key = "description") {
                Text(text, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.padding(top = Space.m))
            }
        }
        point.source?.takeIf(String::isNotBlank)?.let { source ->
            item(key = "source") { Notice(PointCopy.source(source)) }
        }
        point.sourceUrl?.let { url ->
            item(key = "link") { TextAction(PointCopy.OPEN_LINK, { runCatching { uriHandler.openUri(url) } }) }
        }
    }
    if (viewer && point?.imageUrl != null) DiscoveryImageViewer(point.imageUrl, onClose = { viewer = false })
}

internal fun overlapLayer(ctx: LayerContext): LayerSlots {
    val points = ctx.discovery.overlapIds.mapNotNull(ctx.discovery.pointsById::get)
    return LayerSlots(
        header = { SheetHeader(PointCopy.overlap(points.size), closeLabel = CommonCopy.CLOSE, onClose = ctx.actions.onBack) },
        body = {
            val d = ctx.discovery
            val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, ctx.actions.onPanelPresentation)
            LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
                items(points, key = { it.id }) { point ->
                    val subject = ctx.subjects[point.subjectId]
                    SpotRow(
                        id = point.id,
                        title = point.displayName,
                        subtitle = subject?.name,
                        imageUrl = point.imageUrl,
                        selected = point.id in ctx.selectedIds,
                        color = workColor(subject?.color, point.subjectId),
                        onOpen = { ctx.actions.onPoint(point.id, false) },
                        onToggle = { ctx.actions.onTogglePoint(point) },
                    )
                }
            }
        },
    )
}
