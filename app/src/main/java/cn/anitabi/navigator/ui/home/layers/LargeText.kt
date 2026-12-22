package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space

/** From here on two texts beside each other leave each other only a few characters a line. */
private const val LARGE_FONT_SCALE = 1.3f

@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale >= LARGE_FONT_SCALE

/**
 * The header of a layer with one [action] in words. In large text the action goes down to the
 * subtitle's line, because beside the title it takes the room the title needs.
 */
@Composable
internal fun ActionHeader(
    title: String,
    onClose: () -> Unit,
    subtitle: String? = null,
    color: Color? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val isBelow = action != null && isLargeText()
    Column {
        SheetHeader(
            title = title,
            subtitle = subtitle.takeUnless { isBelow },
            closeLabel = CommonCopy.CLOSE,
            onClose = onClose,
            color = color,
            actions = { if (!isBelow) action?.invoke() },
        )
        if (isBelow) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.inkMuted)
                    }
                }
                action()
            }
        }
    }
}

/**
 * Buttons that share a row, each as wide as the others. When the words of one do not fit its
 * share, as in large text on a small phone, they stand below each other in the same order.
 */
@Composable
internal fun ButtonRow(modifier: Modifier = Modifier, buttons: @Composable () -> Unit) {
    Layout(buttons, modifier.fillMaxWidth()) { measurables, constraints ->
        val room = constraints.maxWidth
        val gap = Space.s.roundToPx()
        val widest = measurables.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val share = shareOfRow(room, measurables.size, gap, widest)
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(share ?: room)) }
        if (share != null) {
            layout(room, placeables.maxOf { it.height }) {
                placeables.forEachIndexed { index, button -> button.placeRelative(index * (share + gap), 0) }
            }
        } else {
            val height = placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)
            layout(room, height) {
                placeables.fold(0) { top, button -> button.placeRelative(0, top); top + button.height + gap }
            }
        }
    }
}

/** How wide each of [count] buttons is in a row of [room], or null when the [widest] of them does not fit in that. */
internal fun shareOfRow(room: Int, count: Int, gap: Int, widest: Int): Int? {
    if (count == 0) return null
    return ((room - gap * (count - 1)) / count).takeIf { it >= widest }
}
