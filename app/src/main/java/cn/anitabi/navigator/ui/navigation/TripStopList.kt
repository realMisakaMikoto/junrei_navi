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
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TimelineEnd
import cn.anitabi.navigator.ui.design.TimelineRow

/**
 * The stops of a trip on one line, in visiting order. Reached stops are greyed and say so in
 * words, the stop being headed for is the one ink circle. A name is whole here however long it is,
 * because a header may have to end it in "…". The [ends] stand on the same line without a number,
 * as nothing is visited there. Shared by the navigation card and saved trips.
 */
@Composable
internal fun TripStopList(
    points: List<PilgrimagePoint>,
    completedIds: Set<String>,
    ends: TripEnds,
    modifier: Modifier = Modifier,
    currentId: String? = null,
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        val numbers = ends.endpoints.numbers(points)
        ends.start?.let { TimelineEnd(it, isStart = true) }
        points.forEachIndexed { index, point ->
            val place = placeNameOf(point.name)
            val number = numbers[index]
            if (number == null) {
                TimelineEnd("${ends.endpoints.label(point.id)} · ${place.name}", isStart = point.id == ends.endpoints.origin)
                return@forEachIndexed
            }
            val completed = point.id in completedIds
            // The place the user is at stays the last one headed for until there is another.
            val current = !completed && point.id == currentId
            TimelineRow(
                number = number,
                mark = when {
                    completed -> StopMark.DONE
                    current -> StopMark.NEXT
                    else -> StopMark.AHEAD
                },
                first = index == 0 && ends.start == null,
                last = index == points.lastIndex && ends.back == null,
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
                    )
                    place.work?.let { Text(it, color = c.inkMuted, style = MaterialTheme.typography.labelMedium) }
                }
                if (completed) {
                    Spacer(Modifier.width(Space.s))
                    Text(NavigationCopy.STOP_DONE, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        ends.back?.let { TimelineEnd(it, isStart = false) }
    }
}
