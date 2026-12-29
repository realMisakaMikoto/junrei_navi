package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.AmapReason
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.QueryPause
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isStationary
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.hasSettledOn

internal data class AmapSection(val endpoints: String, val reason: AmapReason, val pause: QueryPause? = null)

/** Match the stop list by destination ID, even if several places share one name or one location. */
internal fun TourPlan.amapSections(
    sections: List<TransitJourneySection>,
    firstNumber: Int,
    origin: String,
): List<AmapSection> {
    if (externalMap != null || legs.none { it.amapReason != null }) return emptyList()
    fun label(index: Int): String? = orderedPoints.getOrNull(index)?.let {
        "${firstNumber + index} ${placeNameOf(it.name).name}"
    }
    return sections.mapNotNull { section ->
        val leg = section.legs.firstOrNull {
            it.provider == MapProvider.AMAP && !it.isStationary && it.amapReason != null
        } ?: return@mapNotNull null
        val index = placeOf(section)
        val from = label(index - 1) ?: origin
        val to = label(index) ?: GuidanceCopy.START
        AmapSection("$from → $to", requireNotNull(leg.amapReason), leg.baiduPause)
    }
}

@Composable
internal fun AmapDetails(sections: List<AmapSection>, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(sections) { mutableStateOf(false) }
    val isMeant = hasSettledOn(expanded)
    val first = sections.firstOrNull { it.pause != null }
        ?: sections.firstOrNull { it.reason != AmapReason.SAME_REQUEST } ?: sections.first()
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth().padding(vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(PreviewCopy.amapCount(sections.size), color = c.ink, style = MaterialTheme.typography.titleSmall)
        val visible = if (expanded) sections else listOf(first)
        for ((index, section) in visible.withIndex()) {
            val pause = section.pause
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(section.endpoints, color = c.ink, style = MaterialTheme.typography.bodyMedium)
                if (pause == null) {
                    MutedLine(PreviewCopy.amapReason(section.reason))
                } else if (visible.indexOfFirst { it.pause == pause } == index) {
                    val count = sections.count { it.pause == pause }
                    val scope = if (count > 1) "共 $count 段受影响。" else ""
                    MutedLine(scope + PreviewCopy.pauseReason(pause))
                }
            }
        }
        if (sections.size > 1) {
            TextAction(
                if (expanded) CommonCopy.COLLAPSE else PreviewCopy.showAmapSections(sections.size),
                onClick = { if (isMeant) expanded = !expanded },
            )
        }
    }
}
