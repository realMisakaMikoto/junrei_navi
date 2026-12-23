package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints

/**
 * Buttons that belong together. They stand side by side while all of them can say their words on
 * one line. With longer words or larger text they stand one below the other in the same order, so
 * the one that leads on is the lowest. Each fills its place; none of them needs a weight.
 */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { buttons, constraints ->
        val width = constraints.maxWidth
        val gap = Space.s.roundToPx()
        val gaps = gap * (buttons.size - 1).coerceAtLeast(0)
        val shares = shareWidth(buttons.map { it.maxIntrinsicWidth(Constraints.Infinity) }, width - gaps)
        val placed = buttons.mapIndexed { index, button -> button.measure(Constraints.fixedWidth(shares?.get(index) ?: width)) }
        if (shares != null) {
            layout(width, placed.maxOfOrNull { it.height } ?: 0) {
                placed.fold(0) { x, button -> button.placeRelative(x, 0); x + button.width + gap }
            }
        } else {
            layout(width, placed.sumOf { it.height } + gaps) {
                placed.fold(0) { y, button -> button.placeRelative(0, y); y + button.height + gap }
            }
        }
    }
}

/**
 * How wide each part of a line gets when it asks for as much as [needs] says and the line has
 * [room]: as even as possible, with every part getting at least what it needs. Null when the line
 * is too short for that.
 */
internal fun shareWidth(needs: List<Int>, room: Int): List<Int>? {
    if (needs.sum() > room) return null
    val widths = needs.toMutableList()
    var left = room
    // The largest goes first: once it has what it needs, the others can share the rest evenly.
    needs.indices.sortedByDescending(needs::get).forEachIndexed { done, part ->
        widths[part] = maxOf(needs[part], left / (needs.size - done))
        left -= widths[part]
    }
    return widths
}
