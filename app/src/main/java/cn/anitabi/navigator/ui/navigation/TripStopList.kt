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
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.design.nameLines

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
    val lines = nameLines()
    Column(modifier.fillMaxWidth()) {
        points.forEachIndexed { index, point ->
            val place = placeNameOf(point.name)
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
                Column(
                    Modifier
                        .weight(1f)
                        .padding(vertical = Space.s)
                        .semantics(mergeDescendants = true) { if (current) stateDescription = NavigationCopy.STOP_NEXT },
                ) {
                    Text(
                        place.name,
                        color = if (completed) c.inkMuted else c.ink,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (current) FontWeight.Medium else FontWeight.Normal,
                        maxLines = lines,
                        overflow = TextOverflow.Ellipsis,
                    )
                    place.work?.let { work ->
                        Text(
                            work,
                            color = c.inkMuted,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = lines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (completed) {
                    Spacer(Modifier.width(Space.s))
                    Text(NavigationCopy.STOP_DONE, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
