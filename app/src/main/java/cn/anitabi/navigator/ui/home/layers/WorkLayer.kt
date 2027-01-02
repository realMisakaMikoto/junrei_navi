package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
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
import cn.anitabi.navigator.data.journal.venueShots
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.ChipRow
import cn.anitabi.navigator.ui.design.PlainChip
import cn.anitabi.navigator.ui.journal.OriginChooser
import cn.anitabi.navigator.ui.journal.retakeIds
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
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.hasEpisodes
import cn.anitabi.navigator.ui.home.isLoadingDetailsOf
import cn.anitabi.navigator.ui.home.spotTiming
import cn.anitabi.navigator.ui.home.subjectGroups
import cn.anitabi.navigator.ui.home.unselectedPoints
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.suggestOuting
import cn.anitabi.navigator.ui.search.BulkChange

internal fun workLayer(ctx: LayerContext, subjectId: Long): LayerSlots {
    val subject = ctx.subjects[subjectId]
    val points = subject?.pointIds?.mapNotNull(ctx.discovery.pointsById::get).orEmpty()
    val remaining = points.count { it.id !in ctx.selectedIds }
    val areas = points.groupBy { ctx.discovery.areas?.byId?.get(it.id) ?: UNKNOWN_AREA }.entries.sortedByDescending { it.value.size }
    return ctx.slotsWithButtons(
        header = {
            ActionHeader(
                title = subject?.name ?: ctx.missingTitle,
                subtitle = subject?.let {
                    val hasSummary = subjectId in ctx.ui.selection.bulkChanges && subjectId !in ctx.workAreas
                    remember(points, ctx.discovery.areas, remaining, hasSummary) {
                        val ready = points.count { it.detailsLoaded }
                        val areas = points.mapNotNull { point -> ctx.discovery.areas?.byId?.get(point.id) }.distinct().size
                        if (remaining < points.size && !hasSummary) {
                            val action = if (remaining > 0) "可加 $remaining 个" else "全作已选"
                            "已选 ${points.size - remaining} / ${points.size} 个镜头 · $action"
                        } else if (ready < points.size) "索引 ${points.size} 个机位 · 已核对 $ready 个"
                        else listOfNotNull("$areas 个片区".takeIf { areas > 0 }, "${venueShots(points).size} 个地点",
                            "${points.size} 个镜头").joinToString(" · ")
                    }
                },
                onClose = ctx.actions.onBack,
                color = subject?.let { workColor(it.color, subjectId) },
                // Without a map on screen there is nothing the places could be framed on.
                action = if (points.isEmpty() || ctx.discovery.listMode) null else {
                    { TextAction(WorkCopy.ALL_POINTS, { ctx.actions.onFitSubject(subjectId) }, Modifier.testTag(TestTags.WORK_ALL_POINTS)) }
                },
            )
        },
        buttons = if (points.isEmpty()) null else {
            {
                val active = areas.firstOrNull { it.key == ctx.workAreas[subjectId] }
                if (active == null) WorkActions(ctx, subjectId, remaining)
                else AreaActions(ctx, subjectId, remaining, active)
            }
        },
        body = { buttons -> WorkBody(ctx, subjectId, points, areas, buttons) },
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

@Composable
private fun AreaActions(
    ctx: LayerContext,
    subjectId: Long,
    remaining: Int,
    area: Map.Entry<String, List<DiscoveryPoint>>,
) {
    val missing = area.value.filterNot { it.id in ctx.selectedIds }
    val change = ctx.ui.selection.bulkChanges[subjectId]?.lastOrNull()
    // A double tap must not add the rest of the work or undo a second batch.
    val ready = hasSettledOn(Triple(area.key, remaining, change))
    ButtonRow {
        if (change != null) {
            UndoButton(ctx, subjectId, change, ready, Modifier.testTag("work_undo"))
        } else {
            val pinned = subjectId in ctx.discovery.scope.pinnedIds
            OutlineButton(if (pinned) ScopeCopy.UNPIN else ScopeCopy.PIN, {
                if (ready) ctx.actions.onSetPinned(listOf(subjectId), !pinned)
            }, Modifier.testTag(TestTags.WORK_PIN))
        }
        if (remaining > 0) OutlineButton(WorkCopy.addAll(remaining), {
            if (ready) {
                val count = ctx.actions.onAddAll(subjectId)
                if (count > 0) ctx.toast(WorkCopy.addedAll(count))
            }
        }, Modifier.testTag(TestTags.WORK_ADD_ALL))
    }
    if (missing.isNotEmpty()) InkButton(WorkCopy.addArea(area.key, missing.size), {
        if (ready) {
            val count = ctx.actions.onAddShots(subjectId, missing)
            if (count > 0) ctx.toast(WorkCopy.addedAll(count))
        }
    }, Modifier.fillMaxWidth().padding(top = Space.s).testTag("work_add_area"))
}

@Composable
private fun UndoButton(ctx: LayerContext, subjectId: Long, change: BulkChange, ready: Boolean, modifier: Modifier) {
    val label = if (change.added) "撤销加入" else "撤销移出"
    OutlineButton("$label ${change.points.size}", {
        if (ready) {
            val count = ctx.actions.onUndoAll(subjectId)
            if (count > 0) ctx.toast("已撤销 $count 个镜头的更改")
        }
    }, modifier)
}

@Composable
private fun AllPlacesButton(ctx: LayerContext, subjectId: Long, remaining: Int, onAdd: (Long) -> Int, modifier: Modifier = Modifier) {
    val tagged = modifier.testTag(TestTags.WORK_ADD_ALL)
    val adds = remaining > 0
    val change = ctx.ui.selection.bulkChanges[subjectId]?.lastOrNull()
    val isMeant = hasSettledOn(Triple(subjectId, remaining, change))
    val tell = { count: Int, words: (Int) -> String -> if (count > 0) ctx.toast(words(count)) }
    if (change != null) {
        UndoButton(ctx, subjectId, change, isMeant, tagged)
    } else if (adds) {
        InkButton(WorkCopy.addAll(remaining), { if (isMeant) tell(onAdd(subjectId), WorkCopy::addedAll) }, tagged)
    } else {
        OutlineButton(WorkCopy.REMOVE_ALL, { if (isMeant) tell(ctx.actions.onRemoveAll(subjectId), WorkCopy::removedAll) }, tagged)
    }
}

@Composable
private fun androidx.compose.foundation.lazy.LazyItemScope.SelectionSummary(ctx: LayerContext, subjectId: Long, total: Int, remaining: Int, add: (Long) -> Int) {
    val change = ctx.ui.selection.bulkChanges[subjectId]?.lastOrNull()
    val summary = "已选 ${total - remaining} / $total 个镜头"
    if (change == null) {
        val effect = if (remaining > 0) "可加入 $remaining 个" else "可移出 $total 个"
        Notice("$summary · $effect", rowMotion())
    } else {
        val isMeant = hasSettledOn(remaining)
        val label = if (remaining > 0) WorkCopy.addAll(remaining) else "移出全部 $total 个"
        NoticeAction(summary, label, {
            if (isMeant) {
                val count = if (remaining > 0) add(subjectId) else ctx.actions.onRemoveAll(subjectId)
                if (count > 0) ctx.toast(if (remaining > 0) WorkCopy.addedAll(count) else WorkCopy.removedAll(count))
            }
        }, rowMotion())
    }
}

@Composable
private fun WorkBody(
    ctx: LayerContext,
    subjectId: Long,
    points: List<DiscoveryPoint>,
    areas: List<Map.Entry<String, List<DiscoveryPoint>>>,
    buttons: LayerButtons?,
) {
    val d = ctx.discovery
    val actions = ctx.actions
    val subject = ctx.subjects[subjectId]
    val color = workColor(subject?.color, subjectId)
    val book = LocalBook.current
    val journal = book?.store?.state?.collectAsStateWithLifecycle()?.value
    val retakes = remember(points, journal?.visits) {
        val ids = journal?.visits.orEmpty().retakeIds()
        points.filter { it.id in ids }.mapTo(mutableSetOf()) { it.id }
    }
    val chosenArea = areas.firstOrNull { it.key == ctx.workAreas[subjectId] }
    var requestedOrder by rememberSaveable(subjectId) { mutableStateOf(WorkOrder.NORMAL) }
    // The last retake can be finished while this sheet is covered by the camera.
    val order = when {
        requestedOrder == WorkOrder.RETAKES && retakes.isEmpty() -> WorkOrder.NORMAL
        chosenArea != null -> WorkOrder.AREA
        else -> requestedOrder
    }
    var choosing by rememberSaveable(subjectId) { mutableStateOf(false) }
    var lat by rememberSaveable(subjectId) { mutableStateOf<Double?>(null) }
    var lon by rememberSaveable(subjectId) { mutableStateOf<Double?>(null) }
    var originName by rememberSaveable(subjectId) { mutableStateOf("") }
    fun sortFrom(origin: GeoPoint, name: String) {
        lat = origin.latitude
        lon = origin.longitude
        originName = name
        ctx.workAreas.remove(subjectId)
        requestedOrder = WorkOrder.NEARBY
        choosing = false
    }
    if (choosing && book != null) {
        val anchor = if (lat != null && lon != null) GeoPoint(requireNotNull(lat), requireNotNull(lon))
            else book.here ?: subject?.center ?: points.firstOrNull()?.coordinate
        OriginChooser(book, anchor, dismiss = { choosing = false }) {
            sortFrom(it.point.coordinate, it.name)
        }
    }
    val distances = remember(points, order, lat, lon) {
        if (order != WorkOrder.NEARBY || lat == null || lon == null) emptyMap()
        else {
            val start = GeoPoint(requireNotNull(lat), requireNotNull(lon))
            points.associate { it.id to TourOptimizer.haversineMeters(start, it.coordinate) }
        }
    }
    val episodes = remember(points) { hasEpisodes(points) }
    val venues = remember(points) { venueShots(points) }
    val multiple = venues.size < points.size
    var byVenue by rememberSaveable(subjectId) { mutableStateOf(false) }
    val venueMode = byVenue && multiple
    val byEpisode = !venueMode && d.groupByEpisode && episodes
    val groups = remember(points, byEpisode, venueMode, order, areas, chosenArea, distances, retakes) {
        when {
            order == WorkOrder.AREA -> areas.sortedByDescending { it == chosenArea }.map { it.key to it.value }
            order == WorkOrder.NEARBY -> listOf("按距离" to points.sortedBy { distances[it.id] })
            order == WorkOrder.RETAKES -> listOf(
                "待补拍" to points.filter { it.id in retakes }, "其他镜头" to points.filterNot { it.id in retakes },
            ).filter { it.second.isNotEmpty() }
            venueMode -> venues.mapIndexed { index, frames -> "${index + 1} · ${frames.first().displayName}" to frames }
            else -> subjectGroups(points, byEpisode, WorkCopy.UNGROUPED, CommonCopy::episode)
        }
    }
    var folded by rememberSaveable(subjectId) { mutableStateOf(listOf<String>()) }
    val listState = rememberLayerListState(d.panel.current.key, d.panel.presentation, actions.onPanelPresentation)
    val prefix = if (order == WorkOrder.NORMAL) "$byEpisode:$venueMode" else order.name
    fun toggle(request: WorkOrder) {
        if (request == WorkOrder.AREA && order != request) {
            ctx.workAreas[subjectId] = areas.first().key
            // The two action rows otherwise hide the area choices on short phones.
            if (!ctx.isBeside) actions.onDetent(PanelDetent.EXPANDED)
        } else ctx.workAreas.remove(subjectId)
        requestedOrder = if (order == request || request == WorkOrder.AREA) WorkOrder.NORMAL else request
        folded = emptyList()
    }
    val tools: @Composable () -> Unit = {
        if (book != null) ChipRow {
            if (retakes.isNotEmpty()) PlainChip(if (order == WorkOrder.RETAKES) "✓ 待补拍" else "待补拍",
                { toggle(WorkOrder.RETAKES) }, Modifier.testTag("work_retakes"), count = retakes.size)
            PlainChip("智能推荐", { book.suggestOuting(work = subjectId) })
            if (areas.size > 1) PlainChip(if (order == WorkOrder.AREA) "✓ 按片区选" else "按片区选",
                { toggle(WorkOrder.AREA) }, Modifier.testTag("work_areas"))
            PlainChip(if (order == WorkOrder.NEARBY) "✓ 看附近" else "看附近", {
                val here = book.here
                if (order == WorkOrder.NEARBY) toggle(WorkOrder.NEARBY)
                else if (here != null) sortFrom(here, "我的位置") else choosing = true
            }, Modifier.testTag("work_nearby"))
        }
    }
    val toolsFirst = points.size >= 8 || retakes.isNotEmpty() || order != WorkOrder.NORMAL
    val arePinned = hasRoomForPinnedHeadings(listState)
    val detailsMissing = points.any { !it.detailsLoaded }
    LazyColumn(Modifier.fillMaxSize().testTag(TestTags.SHEET_LIST), state = listState, contentPadding = PaddingValues(bottom = Space.l)) {
        if (subject == null) {
            missingRow(ctx)
            return@LazyColumn
        }
        buttonsRow(buttons)
        if (points.isEmpty()) item(key = "empty") { EmptyNote(WorkCopy.NO_POINTS, rowMotion()) }
        if (order != WorkOrder.AREA && points.isNotEmpty() && subjectId in ctx.ui.selection.bulkChanges) item(key = "selected") {
            SelectionSummary(ctx, subjectId, points.size, points.count { it.id !in ctx.selectedIds }, actions.onAddAll)
        }
        if (toolsFirst && book != null) item(key = "suggest") { tools() }
        if (order == WorkOrder.AREA && chosenArea != null) item(key = "area") {
            ChipRow {
                areas.forEach { group ->
                    PlainChip(if (group == chosenArea) "✓ ${group.key}" else group.key,
                        { ctx.workAreas[subjectId] = group.key; folded = emptyList() }, count = group.value.size)
                }
            }
            if (chosenArea.value.all { it.id in ctx.selectedIds }) Notice("${chosenArea.key}的镜头已全部选中")
        }
        if (order == WorkOrder.NEARBY) item(key = "origin") {
            NoticeAction("按与「$originName」的直线距离排列", "更换起点", { choosing = true })
        }
        seriesSections(ctx, subjectId)
        if (order == WorkOrder.NORMAL && (episodes || multiple)) item(key = "mode") {
            val modes = listOfNotNull(WorkCopy.BY_GROUP, WorkCopy.BY_EPISODE.takeIf { episodes }, "按地点".takeIf { multiple })
            Segmented(modes, if (venueMode) modes.lastIndex else if (byEpisode) 1 else 0, {
                byVenue = modes[it] == "按地点"
                if (!byVenue) actions.onGroupByEpisode(modes[it] == WorkCopy.BY_EPISODE)
            }, rowMotion())
        }
        if (detailsMissing) item(key = "details") {
            if (d.data.isLoadingDetailsOf(subjectId)) Notice(CommonCopy.LOADING, rowMotion())
            else NoticeAction(WorkCopy.COULD_NOT_LOAD, CommonCopy.RETRY, { actions.onRetryDetails(subjectId) }, rowMotion())
        }
        val fold = { group: String, heading: Any ->
            folded = if (group in folded) folded - group else folded + group
            listState.holdAtTop(heading)
        }
        placeGroups(groups, prefix, folded, arePinned, fold) { point ->
            SpotRow(
                id = point.id,
                title = point.displayName,
                subtitle = listOfNotNull("待补拍".takeIf { point.id in retakes },
                    distances[point.id]?.let(CommonCopy::straightDistance), spotTiming(point),
                    d.areas?.byId?.get(point.id)).joinToString(" · ").ifBlank { null },
                imageUrl = point.imageUrl,
                selected = point.id in ctx.selectedIds,
                color = color,
                onOpen = { actions.onPoint(point.id, false) },
                onToggle = { actions.onTogglePoint(point) },
                modifier = rowMotion(),
            )
        }
        if (points.isNotEmpty() && !toolsFirst && book != null) item(key = "suggest") { tools() }
    }
}

private const val UNKNOWN_AREA = "区域待确认"
private enum class WorkOrder { NORMAL, AREA, NEARBY, RETAKES }

internal fun remoteWorkLayer(ctx: LayerContext, subjectId: Long): LayerSlots {
    val work = ctx.ui.selection.remoteWorks[subjectId]
    val points = work?.data?.points.orEmpty()
    val remaining = unselectedPoints(points, subjectId, ctx.selectedIds).size
    return ctx.slotsWithButtons(
        header = {
            SheetHeader(
                title = work?.anime?.let { it.nameCn ?: it.name } ?: WorkCopy.COULD_NOT_LOAD,
                subtitle = work?.data?.let { CommonCopy.frames(it.points.size) },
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
        if (points.isNotEmpty()) item(key = "selected") {
            SelectionSummary(ctx, subjectId, points.size, unselectedPoints(points, subjectId, ctx.selectedIds).size, actions.onAddAllRemote)
        }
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
