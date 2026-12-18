package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TimelineRow

/**
 * The stops of a trip on one line, in visiting order. Reached stops are greyed and say so in
 * words, the stop being headed for is the one ink circle. Shared by the navigation card and
 * saved trips.
 */
@Composable
internal fun TripStopList(
    points: List<PilgrimagePoint>,
    completedIds: Set<String>,
    modifier: Modifier = Modifier,
    currentId: String? = null,
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        points.forEachIndexed { index, point ->
            val completed = point.id in completedIds
            val current = point.id == currentId
            TimelineRow(
                number = index + 1,
                mark = when {
                    completed -> StopMark.DONE
                    current -> StopMark.NEXT
                    else -> StopMark.AHEAD
                },
                first = index == 0,
                last = index == points.lastIndex,
            ) {
                Text(
                    point.name,
                    color = if (completed) c.inkMuted else c.ink,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (current) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = Space.s)
                        .semantics { if (current) stateDescription = NavigationCopy.STOP_NEXT },
                )
                if (completed) {
                    Spacer(Modifier.width(Space.s))
                    Text(NavigationCopy.STOP_DONE, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
