package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ScopeCopy
import cn.anitabi.navigator.ui.design.ChipRow
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.ToggleChip
import cn.anitabi.navigator.ui.design.WorkChip
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rowMotion

/**
 * The works on the map together with [subjectId], and others that can be added to them. Nothing
 * stands here while the series is being looked up, or when the work has none.
 */
internal fun LazyListScope.seriesSections(ctx: LayerContext, subjectId: Long) {
    val series = ctx.discovery.series?.takeIf { it.subjectId == subjectId } ?: return
    val actions = ctx.actions
    val pinned = ctx.discovery.scope.pinnedIds
    val members = series.members.mapNotNull(ctx.subjects::get)
    val others = members.filter { it.id != subjectId }
    val related = series.related.mapNotNull(ctx.subjects::get)
    if (series.failed) item(key = "series-failed") {
        NoticeAction(ScopeCopy.SERIES_FAILED, CommonCopy.RETRY, actions.onRetrySeries, rowMotion())
    }
    if (others.isNotEmpty()) {
        item(key = "series-title") {
            GroupHeading(ScopeCopy.series(others.size), rowMotion(), trailing = {
                val ids = members.map { it.id }
                val all = pinned.containsAll(ids)
                val isMeant = hasSettledOn(all)
                TextAction(
                    if (all) ScopeCopy.UNPIN else ScopeCopy.PIN_ALL, { if (isMeant) actions.onSetPinned(ids, !all) },
                    Modifier.testTag(TestTags.SERIES_PIN_ALL),
                )
            })
        }
        item(key = "series") {
            ChipRow(rowMotion()) {
                others.forEach { work ->
                    WorkChip(
                        work.name, workColor(work.color, work.id), { actions.onSubject(work.id) },
                        Modifier.testTag(TestTags.seriesChip(work.id)),
                    )
                }
            }
        }
    }
    if (related.isNotEmpty()) {
        item(key = "related-title") { SectionTitle(ScopeCopy.RELATED, rowMotion()) }
        item(key = "related") {
            ChipRow(rowMotion()) {
                related.forEach { work ->
                    val kept = work.id in pinned
                    ToggleChip(
                        work.name, kept, { actions.onSetPinned(listOf(work.id), !kept) },
                        Modifier.testTag(TestTags.relatedChip(work.id)),
                    )
                }
            }
        }
    }
}
