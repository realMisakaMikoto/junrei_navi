package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.Figure
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.ROW_BLEED
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.WorkDot
import cn.anitabi.navigator.ui.design.bleed
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.discovery.DiscoveryImageViewer
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.ui.journal.SceneActions
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import cn.anitabi.navigator.ui.discovery.namesakesAmong
import cn.anitabi.navigator.ui.home.isLoadingDetailsOf
import cn.anitabi.navigator.ui.home.placeLine
import cn.anitabi.navigator.ui.home.sceneBadge
import cn.anitabi.navigator.ui.theme.NumericTextStyle

internal fun pointLayer(ctx: LayerContext, pointId: String): LayerSlots {
    val point = ctx.discovery.pointsById[pointId]
    val selected = pointId in ctx.selectedIds
    return ctx.slotsWithButtons(
        header = {
            SheetHeader(
                title = point?.displayName ?: ctx.missingTitle,
                closeLabel = CommonCopy.CLOSE,
                onClose = ctx.actions.onBack,
            )
        },
        buttons = point?.let {
            {
                val modifier = Modifier.fillMaxWidth().testTag(TestTags.DISCOVERY_POINT_SELECT)
                val isMeant = hasSettledOn(selected)
                val toggle = { if (isMeant) ctx.actions.onTogglePoint(point) }
                if (selected) OutlineButton(PointCopy.ADDED, toggle, modifier, icon = Icons.Rounded.Check)
                else InkButton(PointCopy.ADD, toggle, modifier, icon = Icons.Rounded.Add)
            }
        },
        body = { buttons -> PointBody(ctx, point, buttons) },
    )
}

@Composable
private fun PointBody(ctx: LayerContext, point: DiscoveryPoint?, buttons: LayerButtons?) {
    val d = ctx.discovery
    val actions = ctx.actions
    val c = LocalAppColors.current
    var viewer by rememberSaveable(point?.id) { mutableStateOf(false) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        if (point == null) {
            missingRow(ctx)
            return@LazyColumn
        }
        val subject = ctx.subjects[point.subjectId]
        val scene = sceneBadge(point)
        buttonsRow(buttons)
        // Before the details of the place are there nobody knows whether it has a picture.
        if (point.imageUrl != null || point.detailsLoaded) item(key = "screenshot") {
            if (point.imageUrl != null) Screenshot(point.imageUrl, point.displayName, rowMotion(), onClick = { viewer = true })
            else Notice(PointCopy.NO_IMAGE, rowMotion())
        }
        if (subject != null) item(key = "journal") {
            SceneActions(point.asScene(subject), rowMotion())
        }
        if (subject != null) item(key = "work") {
            SceneRow(subject.name, workColor(subject.color, subject.id), scene, { actions.onSubject(subject.id) }, rowMotion().testTag(TestTags.workChip(subject.id)))
        } else if (scene != null) item(key = "scene") {
            Text(scene, style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle), color = c.inkMuted, modifier = rowMotion().padding(top = Space.m))
        }
        d.location?.let { here ->
            item(key = "distance") {
                Figure(
                    CommonCopy.distance(TourOptimizer.haversineMeters(here, point.coordinate)),
                    rowMotion().padding(top = Space.s),
                    caption = PointCopy.STRAIGHT,
                )
            }
        }
        if (!point.detailsLoaded) item(key = "details") {
            if (d.data.isLoadingDetailsOf(point.subjectId)) Notice(CommonCopy.LOADING, rowMotion())
            else NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, { actions.onRetryDetails(point.subjectId) }, rowMotion())
        }
        point.description?.takeIf(String::isNotBlank)?.let { text ->
            item(key = "description") {
                Text(text, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = rowMotion().padding(top = Space.m))
            }
        }
        point.source?.takeIf(String::isNotBlank)?.let { source ->
            item(key = "source") { Notice(PointCopy.source(source), rowMotion()) }
        }
        point.sourceUrl?.let { url -> item(key = "link") { SceneLink(url, ctx.toast, rowMotion()) } }
    }
    if (viewer && point?.imageUrl != null) DiscoveryImageViewer(point.imageUrl, onClose = { viewer = false })
}

/** How far the text link reaches left, so its words start on the card's edge line like the text above it. */
private val SCENE_LINK_BLEED = Space.m

/** The way to the page the scene is from. */
@Composable
private fun SceneLink(url: String, toast: (String) -> Unit, modifier: Modifier) {
    val uriHandler = LocalUriHandler.current
    TextAction(
        PointCopy.OPEN_LINK,
        // A phone without a browser, or an address no app takes.
        { if (runCatching { uriHandler.openUri(url) }.isFailure) toast(PointCopy.LINK_FAILED) },
        modifier.bleed(SCENE_LINK_BLEED),
    )
}

/**
 * Which work the place is from and where in it: the work's dot and name, then "EP03 08:12" in
 * even digits, on the next line when the name needs the first one. The whole row opens the work.
 */
@Composable
private fun SceneRow(work: String, color: Color, scene: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = Space.s)
            .heightIn(min = Size.touch)
            .bleed(ROW_BLEED)
            .clip(Shapes.row)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ROW_BLEED),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WorkDot(color)
        Spacer(Modifier.width(Space.s))
        FlowRow(
            Modifier.weight(1f).padding(vertical = Space.xxs),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(work, Modifier.padding(end = Space.s), style = MaterialTheme.typography.bodyLarge, color = c.ink)
            if (scene != null) Text(scene, style = MaterialTheme.typography.bodyMedium.merge(NumericTextStyle), color = c.inkMuted)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.inkFaint)
    }
}

/** All spots share one card. The list of another one starts at its own top, wherever the last one was left. */
@Composable
internal fun rememberSpotListState(d: DiscoveryUiState, onPresentation: (String, PanelPresentation) -> Unit): LazyListState =
    key(d.overlapIds) { rememberLayerListState(d.panel.current.key, d.panel.presentation, onPresentation) }

/** The card is there again after a restart, and then nobody knows its places yet. */
internal fun spotTitle(ctx: LayerContext, knownPlaces: Int): String =
    if (knownPlaces == 0) ctx.missingTitle else PointCopy.overlap(knownPlaces)

internal fun overlapLayer(ctx: LayerContext): LayerSlots {
    val points = ctx.discovery.overlapIds.mapNotNull(ctx.discovery.pointsById::get)
    val namesakes = namesakesAmong(points)
    return LayerSlots(
        header = { SheetHeader(spotTitle(ctx, points.size), closeLabel = CommonCopy.CLOSE, onClose = ctx.actions.onBack) },
        body = {
            val listState = rememberSpotListState(ctx.discovery, ctx.actions.onPanelPresentation)
            LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
                if (points.isEmpty()) missingRow(ctx)
                items(points, key = { it.id }) { point ->
                    val subject = ctx.subjects[point.subjectId]
                    SpotRow(
                        id = point.id,
                        title = point.displayName,
                        subtitle = placeLine(point, namesakes, ctx.subjects),
                        imageUrl = point.imageUrl,
                        selected = point.id in ctx.selectedIds,
                        color = workColor(subject?.color, point.subjectId),
                        onOpen = { ctx.actions.onPoint(point.id, false) },
                        onToggle = { ctx.actions.onTogglePoint(point) },
                        modifier = rowMotion(),
                    )
                }
            }
        },
    )
}
