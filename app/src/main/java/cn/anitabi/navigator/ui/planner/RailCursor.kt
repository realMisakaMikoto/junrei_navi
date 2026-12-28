package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.navigation.RideProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.TIMELINE_RAIL
import cn.anitabi.navigator.ui.design.timelineScale
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** Rows can wrap, fold and gain a timetable. Measure actual stop centres rather than guessing row heights. */
internal class RailCursor {
    var origin by mutableFloatStateOf(0f)
    val centres = mutableStateMapOf<Int, Float>()

    fun at(ride: RideProgress): Float? {
        val start = centres[ride.stop] ?: return null
        val end = centres[ride.stop + 1]
        val shift = if (end == null || ride.fraction <= 0) 0f else
            (end - start) * ride.fraction.coerceIn(.16f, .84f)
        return start - origin + shift
    }

    @Composable
    fun anchor(index: Int, drop: Dp): Modifier {
        val distance = with(LocalDensity.current) { drop.toPx() }
        return Modifier.onGloballyPositioned { centres[index] = it.positionInRoot().y + distance }
    }
}

@Composable
internal fun RailCursor?.pin(index: Int, drop: Dp): Modifier = this?.anchor(index, drop) ?: Modifier

@Composable
internal fun Modifier.rideCursor(cursor: RailCursor?, ride: RideProgress?): Modifier {
    if (cursor == null || ride == null) return this
    val width = TIMELINE_RAIL * timelineScale()
    val colors = LocalAppColors.current
    val requester = remember { BringIntoViewRequester() }
    val padding = with(LocalDensity.current) { 55.dp.toPx() }
    // Bring a new call or interval into the viewport once. A user scrolling through
    // the timetable should not be pulled back on every GPS sample.
    LaunchedEffect(cursor, ride.stop, ride.fraction > 0, ride.onBoard) {
        withFrameNanos { }
        val y = snapshotFlow { cursor.at(ride) }.filterNotNull().first()
        requester.bringIntoView(Rect(0f, (y - padding).coerceAtLeast(0f), 1f, y + padding))
    }
    return testTag("ride-progress").bringIntoViewRequester(requester).onGloballyPositioned { cursor.origin = it.positionInRoot().y }
        .drawWithContent {
            drawContent()
            val y = cursor.at(ride) ?: return@drawWithContent
            if (y in 0f..size.height) {
                arrow(y, width.toPx() / 2, colors.location, colors.surface, ride.estimated || ride.locating)
            }
        }
}

@Composable
internal fun Modifier.walkCursor(fraction: Float?, stale: Boolean): Modifier {
    if (fraction == null) return this
    val width = TIMELINE_RAIL * timelineScale()
    val colors = LocalAppColors.current
    return testTag("walk-progress").semantics { contentDescription = if (stale) "步行中，正在定位" else "当前步行段" }
        .drawWithContent {
            drawContent()
            arrow(size.height * fraction.coerceIn(.18f, .82f), width.toPx() / 2, colors.location, colors.surface, stale)
        }
}

private fun DrawScope.arrow(y: Float, rail: Float, tint: Color, border: Color, uncertain: Boolean) {
    val rtl = layoutDirection == LayoutDirection.Rtl
    val p = Offset(if (rtl) size.width - rail else rail, y)
    val r = 8.dp.toPx()
    val dx = if (rtl) -r else r
    drawCircle(tint.copy(alpha = .26f), r * 1.65f, p)
    drawPath(Path().apply {
        moveTo(p.x + dx * .8f, y - r * .85f)
        lineTo(p.x + dx * 1.95f, y)
        lineTo(p.x + dx * .8f, y + r * .85f)
        close()
    }, tint)
    drawCircle(border, r * 1.26f, p)
    drawCircle(tint, r, p)
    if (uncertain) drawCircle(border, r * .52f, p)
}
