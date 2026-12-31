package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.PhotoLibrary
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.Figure
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.PlanButton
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
import androidx.compose.runtime.remember
import cn.anitabi.navigator.data.journal.venueShots
import cn.anitabi.navigator.data.journal.asScene
import cn.anitabi.navigator.ui.journal.FavoriteSceneAction
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.journal.SceneViewer
import cn.anitabi.navigator.ui.journal.protectedRoute
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import cn.anitabi.navigator.ui.discovery.namesakesAmong
import cn.anitabi.navigator.ui.home.isLoadingDetailsOf
import cn.anitabi.navigator.ui.home.placeLine
import cn.anitabi.navigator.ui.home.sceneBadge

internal fun pointLayer(ctx: LayerContext, pointId: String): LayerSlots {
    val point = ctx.discovery.pointsById[pointId]
    return ctx.slotsWithButtons(
        header = {
            SheetHeader(
                title = point?.displayName ?: ctx.missingTitle,
                subtitle = point?.takeIf { it.imageUrl == null }?.let(::sceneBadge),
                closeLabel = CommonCopy.CLOSE,
                onClose = ctx.actions.onBack,
            )
        },
        buttons = point?.let { { PointActions(ctx, it) } },
        body = { buttons -> PointBody(ctx, point, buttons) },
    )
}

@Composable
private fun PointActions(ctx: LayerContext, point: DiscoveryPoint) {
    val book = LocalBook.current
    val subject = ctx.subjects[point.subjectId]
    val scene = remember(point, subject) { point.asScene(subject) }
    val route = book?.app?.plannerDraftRepository?.state?.collectAsStateWithLifecycle()?.value
    val journal = book?.store?.state?.collectAsStateWithLifecycle()?.value
    // A route opened from a saved tour or a particular date owns its stops. Collect separately.
    val linked = route?.protectedRoute == true
    val collected = journal?.collected?.any { it.id == point.id } == true
    val selected = collected || !linked && point.id in ctx.selectedIds
    val ready = hasSettledOn(selected to linked)
    fun toggle() {
        if (!ready) return
        if (book != null && (linked || collected)) {
            book.edit { current ->
                if (collected) current.withoutCollected(listOf(scene))
                else current.copy(collected = (current.collected + scene).distinctBy { it.id })
            }
        } else ctx.actions.onTogglePoint(point)
    }
    ButtonRow {
        if (book != null && subject != null) FavoriteSceneAction(scene)
        val modifier = Modifier.testTag(TestTags.DISCOVERY_POINT_SELECT)
        if (selected) OutlineButton(PointCopy.ADDED, { toggle() }, modifier, icon = Icons.Rounded.Check)
        else PlanButton(PointCopy.ADD, { toggle() }, modifier, enabled = route?.initialized != false, icon = Icons.Rounded.Add)
    }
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
        buttonsRow(buttons)
        // Before the details of the place are there nobody knows whether it has a picture.
        if (point.imageUrl != null || point.detailsLoaded) item(key = "screenshot") {
            if (point.imageUrl != null) Screenshot(point.imageUrl, point.displayName, rowMotion(), caption = sceneBadge(point), onClick = { viewer = true })
            else Notice(PointCopy.NO_IMAGE, rowMotion())
        }
        if (subject != null) item(key = "journal") {
            LocalBook.current?.let { book ->
                TextAction("镜头详情", { book.open(Page.View(point.asScene(subject))) },
                    rowMotion().fillMaxWidth().padding(top = Space.s).testTag("scene_open"), icon = Icons.Rounded.PhotoLibrary)
            }
            ctx.discovery.areas?.byId?.get(point.id)?.let { city -> Notice(city) }
        }
        if (subject != null) item(key = "work") {
            SceneRow(subject.name, workColor(subject.color, subject.id), { actions.onSubject(subject.id) }, rowMotion().testTag(TestTags.workChip(subject.id)))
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
    if (viewer && point?.imageUrl != null) {
        val work = ctx.subjects[point.subjectId]
        val shots = remember(point, work, d.pointsById, ctx.ui.search.venues) {
            val found = ctx.ui.search.venues.firstOrNull { group -> group.size > 1 && group.any { it.id == point.id } }
            if (found != null) return@remember found.map { it.asScene(ctx.subjects[it.subjectId]) }
            val related = work?.pointIds.orEmpty().mapNotNull(d.pointsById::get)
                .filter { it.id != point.id && it.imageUrl != null }
            venueShots(listOf(point) + related).first().map { it.asScene(work) }
        }
        SceneViewer(point.asScene(work), shots, { viewer = false }) { actions.onPoint(it.id, false) }
    }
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

/** Work name opens the list of other scenes. */
@Composable
private fun SceneRow(work: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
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
        Text(work, Modifier.weight(1f).padding(end = Space.s, top = Space.xxs, bottom = Space.xxs),
            style = MaterialTheme.typography.bodyLarge, color = c.ink)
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
