package cn.anitabi.navigator.ui.design

/** Where a row of a list lies: its place in the order, its upper edge and its height, in pixels. */
internal data class RowSlot(val place: Int, val top: Float, val height: Int) {
    val middle: Float get() = top + height / 2f
}

/**
 * The place a row held by a finger has come to. A row below gives way once the lower edge of the
 * held one has passed its middle, a row above once the upper edge has. When the two have changed
 * places, that same line lies on the other side of the held row, so rows of different heights
 * never swap to and fro under a finger that rests.
 *
 * [from] is the place the held row has in the list as it is laid out, [others] are the rows laid
 * out around it. The answer stays within [allowed].
 */
internal fun placeOfHeldRow(from: Int, top: Float, height: Int, others: List<RowSlot>, allowed: IntRange): Int {
    if (allowed.isEmpty()) return from
    val below = others.filter { it.place > from && it.middle < top + height }.maxOfOrNull(RowSlot::place)
    val above = others.filter { it.place < from && it.middle > top }.minOfOrNull(RowSlot::place)
    return (below ?: above ?: from).coerceIn(allowed)
}

/**
 * How fast a list runs under a row held at one of its edges, in pixels a second; negative is
 * towards its start. The deeper the row reaches into the [zone] along an edge, the faster. Only
 * the way it has [travelled] in the hand counts: one that lay at the edge before stays put.
 */
internal fun edgeSpeed(top: Float, height: Int, windowHeight: Float, travelled: Float, zone: Float, fastest: Float): Float {
    val reach = when {
        travelled < 0f -> (top - zone).coerceIn(travelled, 0f)
        travelled > 0f -> (top + height - (windowHeight - zone)).coerceIn(0f, travelled)
        else -> 0f
    }
    return (reach / zone).coerceIn(-1f, 1f) * fastest
}
