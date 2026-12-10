package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.theme.NumericTextStyle

private val STOP_ROW_MIN = 44.dp
private val STOP_NUMBER_MIN = 26.dp

/**
 * Numbered stops of a trip in visiting order. Reached stops are greyed and say so in words,
 * the stop being headed for is bold. Shared by the navigation card and saved trips.
 */
@Composable
internal fun TripStopList(
    points: List<PilgrimagePoint>,
    completedIds: Set<String>,
    modifier: Modifier = Modifier,
    currentId: String? = null,
) {
    Column(modifier.fillMaxWidth()) {
        points.forEachIndexed { index, point ->
            TripStopRow(
                number = index + 1,
                name = point.name,
                completed = point.id in completedIds,
                current = point.id == currentId,
            )
        }
    }
}

@Composable
private fun TripStopRow(number: Int, name: String, completed: Boolean, current: Boolean) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = STOP_ROW_MIN), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .defaultMinSize(STOP_NUMBER_MIN, STOP_NUMBER_MIN)
                .background(if (completed) c.inkFaint else c.ink, CircleShape)
                .padding(horizontal = Space.xxs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                color = c.onInk,
                style = MaterialTheme.typography.labelMedium.merge(NumericTextStyle),
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(Space.m))
        Text(
            name,
            color = if (completed) c.inkMuted else c.ink,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { if (current) stateDescription = NavigationCopy.STOP_NEXT },
        )
        if (completed) {
            Spacer(Modifier.width(Space.s))
            Text(NavigationCopy.STOP_DONE, color = c.inkMuted, style = MaterialTheme.typography.labelMedium)
        }
    }
}
