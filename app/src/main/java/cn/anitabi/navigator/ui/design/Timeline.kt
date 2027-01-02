package cn.anitabi.navigator.ui.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.theme.NumericTextStyle

/** Where a stop stands on the way: behind, the one being headed for, or still ahead. */
enum class StopMark { DONE, NEXT, AHEAD }

/** Width of the column the circles and the line run in; rows that sit on the same line share it. */
internal val TIMELINE_RAIL = 28.dp
internal val TIMELINE_LINE = 1.5.dp
private val NODE_SIZE = 26.dp
private val END_DOT = 10.dp

/** Air kept between a circle or a dot and the line that leaves it. */
private val NODE_GAP = Space.xxs

/** Past this the rail would take the room of the names beside it. */
private const val MAX_RAIL_SCALE = 2f

/**
 * How much wider the rail and its circles are than at the ordinary text size: they grow with
 * large text, so a two-digit stop still fits inside its circle.
 */
@Composable
internal fun timelineScale(): Float = LocalDensity.current.fontScale.coerceIn(1f, MAX_RAIL_SCALE)

/**
 * One stop on a line of stops: its number in a circle, joined to the stops before and after it
 * by a thin line. The rows must touch each other for the line to run through, so a list of them
 * is laid out without space between its rows.
 */
@Composable
fun TimelineRow(
    number: Int?,
    mark: StopMark,
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    minHeight: Dp = Size.touch,
    content: @Composable RowScope.() -> Unit,
) {
    val nodeSize = (if (number == null) END_DOT else NODE_SIZE) * timelineScale()
    RailRow({
        if (number != null) StopNode(number, mark, nodeSize)
        else Box(Modifier.size(nodeSize).background(LocalAppColors.current.inkMuted, CircleShape))
    }, nodeSize, first, last, modifier, minHeight, content)
}

/**
 * Where the way begins or ends with no stop to visit, as at the user's own position or back at
 * the start: a dot on the same line, and in words what is there.
 */
@Composable
internal fun TimelineEnd(label: String, isStart: Boolean, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val dotSize = END_DOT * timelineScale()
    val dot: @Composable () -> Unit = { Box(Modifier.size(dotSize).background(c.inkMuted, CircleShape)) }
    RailRow(dot, dotSize, first = isStart, last = !isStart, modifier, Size.touch) {
        Text(label, Modifier.weight(1f).padding(vertical = Space.s), color = c.inkMuted, style = MaterialTheme.typography.bodyLarge)
    }
}

/** A row on the line: [node] in the rail, joined to the rows before and after it, and [content] beside it. */
@Composable
private fun RailRow(
    node: @Composable () -> Unit,
    nodeSize: Dp,
    first: Boolean,
    last: Boolean,
    modifier: Modifier,
    minHeight: Dp,
    content: @Composable RowScope.() -> Unit,
) {
    val line = LocalAppColors.current.hairline
    val railWidth = TIMELINE_RAIL * timelineScale()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .drawBehind {
                val rail = railWidth.toPx() / 2
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rail else rail
                val reach = nodeSize.toPx() / 2 + NODE_GAP.toPx()
                val middle = size.height / 2
                val stroke = TIMELINE_LINE.toPx()
                if (!first) drawLine(line, Offset(x, 0f), Offset(x, middle - reach), stroke)
                if (!last) drawLine(line, Offset(x, middle + reach), Offset(x, size.height), stroke)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(railWidth), contentAlignment = Alignment.Center) { node() }
        Spacer(Modifier.width(Space.m))
        content()
    }
}

/** The numbered circle: ink for the stop being headed for, an outline ahead of it, muted paper behind it. */
@Composable
private fun StopNode(number: Int, mark: StopMark, size: Dp) {
    val c = LocalAppColors.current
    val fill by animateColorAsState(
        when (mark) {
            StopMark.DONE -> c.surfaceStrong
            StopMark.NEXT -> c.ink
            StopMark.AHEAD -> c.surface
        },
        Motion.fade(),
        label = "stop fill",
    )
    val edge by animateColorAsState(
        when (mark) {
            StopMark.DONE -> c.surfaceStrong
            StopMark.NEXT -> c.ink
            StopMark.AHEAD -> c.inkFaint
        },
        Motion.fade(),
        label = "stop edge",
    )
    val ink by animateColorAsState(
        when (mark) {
            StopMark.DONE -> c.inkMuted
            StopMark.NEXT -> c.onInk
            StopMark.AHEAD -> c.ink
        },
        Motion.fade(),
        label = "stop number",
    )
    Box(
        Modifier
            // A number of three digits is wider than the rail and reaches a little past both its sides.
            .wrapContentWidth(unbounded = true)
            .defaultMinSize(size, size)
            .background(fill, CircleShape)
            .border(TIMELINE_LINE, edge, CircleShape)
            .padding(horizontal = Space.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text("$number", color = ink, style = MaterialTheme.typography.labelMedium.merge(NumericTextStyle), maxLines = 1, softWrap = false)
    }
}
