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

internal data class AmapSection(val endpoints: String, val reason: AmapReason)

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
        val reason = section.legs.firstNotNullOfOrNull { leg ->
            leg.amapReason.takeIf { leg.provider == MapProvider.AMAP && !leg.isStationary }
        } ?: return@mapNotNull null
        val index = placeOf(section)
        val from = label(index - 1) ?: origin
        val to = label(index) ?: GuidanceCopy.START
        AmapSection("$from → $to", reason)
    }
}

@Composable
internal fun AmapDetails(sections: List<AmapSection>, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(sections) { mutableStateOf(false) }
    val isMeant = hasSettledOn(expanded)
    val first = sections.firstOrNull { it.reason != AmapReason.SAME_REQUEST } ?: sections.first()
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth().padding(vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(PreviewCopy.amapCount(sections.size), color = c.ink, style = MaterialTheme.typography.titleSmall)
        for (section in if (expanded) sections else listOf(first)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(section.endpoints, color = c.ink, style = MaterialTheme.typography.bodyMedium)
                MutedLine(PreviewCopy.amapReason(section.reason))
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
