package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.LayoutDirection
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.home.MapControlAreas
import kotlin.math.ceil

/** The strip follows the card and avoids nearby buttons without affecting the camera. */
@Composable
internal fun BoxScope.MapCreditStrip(
    mapbox: Boolean,
    padding: PaddingValues,
    obstacles: List<ScreenRect>,
    area: MapControlAreas? = null,
    onOpen: () -> Unit,
) {
    val measured = if (area == null) Modifier else Modifier.onGloballyPositioned(area.reserve("credits"))
    MapCredits(mapbox, onOpen, Modifier.align(Alignment.BottomStart).padding(padding).layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val spare = constraints.maxWidth - child.width
        val left = padding.calculateLeftPadding(layoutDirection).roundToPx() +
            if (layoutDirection == LayoutDirection.Ltr) 0 else spare
        val bottom = padding.calculateTopPadding().roundToPx() + constraints.maxHeight
        val lift = creditLift(left, bottom, child.width, child.height, obstacles)
            .coerceAtMost(constraints.maxHeight - child.height)
        layout(child.width, child.height + lift) { child.place(0, 0) }
    }.then(measured))
}

/** Keep the measured source strip above overlapping controls, in map-local pixels. */
internal fun creditLift(left: Int, bottom: Int, width: Int, height: Int, obstacles: List<ScreenRect>): Int {
    var lift = 0
    for (control in obstacles.sortedByDescending { it.bottom }) {
        val y = (bottom - lift).toFloat()
        if (control.intersects(ScreenRect(left.toFloat(), y - height, (left + width).toFloat(), y))) {
            lift = ceil(bottom - control.top).toInt()
        }
    }
    return lift
}
