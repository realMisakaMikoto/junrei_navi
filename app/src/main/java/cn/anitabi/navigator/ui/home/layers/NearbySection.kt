package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.discovery.namesakesAmong
import cn.anitabi.navigator.ui.home.HomeNearby
import cn.anitabi.navigator.ui.home.placeLine

/** The one row that stands in for the places while there are none to show. */
private const val STATUS_KEY = "nearby-status"

/**
 * The places around the user. The heading is there whatever [nearby] says, and one row under it
 * changes its words: a list that is scrolled to this section holds on to its first row, and would
 * run past the places if that row went away while the position is looked for.
 */
internal fun LazyListScope.nearbySection(ctx: LayerContext, nearby: HomeNearby) {
    item(key = "nearby-title") { SectionTitle(HomeCopy.NEARBY, rowMotion()) }
    when (nearby) {
        HomeNearby.Off -> item(key = STATUS_KEY) {
            NoticeAction(HomeCopy.NEARBY_OFF, HomeCopy.NEARBY_ON, ctx.actions.onLocate, rowMotion())
        }
        HomeNearby.Looking -> item(key = STATUS_KEY) { Notice(HomeCopy.NEARBY_LOOKING, rowMotion()) }
        HomeNearby.None -> item(key = STATUS_KEY) {
            // Only pinned works are measured while there are any, so the rest is not said to be far away.
            val isLimited = ctx.discovery.scope.pinnedIds.isNotEmpty()
            Notice(if (isLimited) HomeCopy.NEARBY_NONE_PINNED else HomeCopy.NEARBY_NONE, rowMotion())
        }
        is HomeNearby.Found -> nearbyRows(ctx, nearby)
    }
}

private fun LazyListScope.nearbyRows(ctx: LayerContext, nearby: HomeNearby.Found) {
    val rows = nearby.entries.mapNotNull { entry -> ctx.discovery.pointsById[entry.pointId]?.let { it to entry.distanceMeters } }
    val namesakes = namesakesAmong(rows.map { it.first })
    items(rows, key = { "nearby:" + it.first.id }) { (point, meters) ->
        val subject = ctx.subjects[point.subjectId]
        SpotRow(
            id = point.id,
            title = point.displayName,
            subtitle = listOfNotNull(CommonCopy.straightDistance(meters), placeLine(point, namesakes, ctx.subjects)).joinToString(" · "),
            imageUrl = point.imageUrl,
            selected = point.id in ctx.selectedIds,
            color = workColor(subject?.color, point.subjectId),
            onOpen = { ctx.actions.onPoint(point.id, false) },
            onToggle = { ctx.actions.onTogglePoint(point) },
            modifier = rowMotion(),
        )
    }
}
