package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.MapTarget
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space

/** The way out under a failure that a map app may get around. */
@Composable
internal fun ExternalMapAction(onClick: () -> Unit, modifier: Modifier = Modifier) = OutlineButton(
    text = ExternalMapCopy.OPEN,
    onClick = onClick,
    modifier = modifier.fillMaxWidth().padding(top = Space.m).testTag("external-map-action"),
    icon = Icons.Rounded.Map,
)

/** Opening one destination never changes the draft, an active route or the completed set. */
internal fun TourPlan.nextMapTarget(completed: Set<String>): MapTarget? {
    val next = orderedPoints.firstOrNull { it.id !in completed }
    if (next != null) return MapTarget(next.name, next.coordinate, mode)
    if (endPolicy != EndPolicy.RETURN_TO_START) return null
    return initialStart?.let { MapTarget(ExternalMapCopy.STARTED_FROM, it, mode) }
}
