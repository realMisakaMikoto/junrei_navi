package cn.anitabi.navigator.ui.design

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlin.math.sign
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val NANOS_PER_SECOND = 1_000_000_000f

/** By then the last move has been laid out, so it is the new place that is brought into view. */
private const val FRAMES_UNTIL_LAID_OUT = 2

/** The list around a held row. Every position is counted from the list's upper edge, in pixels. */
internal interface RowWindow {
    val height: Float

    /** The rows that are laid out now, of those that have a place in [places]. */
    fun slots(places: Map<Any, Int>): List<RowSlot>

    fun canScroll(forward: Boolean): Boolean

    fun scrollBy(pixels: Float)
}

internal class ListWindow(private val list: LazyListState) : RowWindow {
    override val height: Float
        get() = with(list.layoutInfo) { viewportEndOffset - viewportStartOffset }.toFloat()

    override fun slots(places: Map<Any, Int>): List<RowSlot> = with(list.layoutInfo) {
        visibleItemsInfo.mapNotNull { item ->
            places[item.key]?.let { RowSlot(it, (item.offset - viewportStartOffset).toFloat(), item.size) }
        }
    }

    override fun canScroll(forward: Boolean): Boolean = if (forward) list.canScrollForward else list.canScrollBackward

    override fun scrollBy(pixels: Float) {
        list.dispatchRawDelta(pixels)
    }
}

/** Where a row lies in its list, as the row itself reports it, and [show], which scrolls to it. */
@Stable
internal class RowPlacement(val show: suspend () -> Unit = {}) {
    var top by mutableFloatStateOf(0f)
        private set
    var height = 0
        private set

    fun placed(top: Float, height: Int) {
        this.top = top
        this.height = height
    }
}

/** The row a finger holds, or the one on its way from there to its place in the list. */
private class HeldRow(val key: Any, val placement: RowPlacement, val liftedAt: Float, var place: Int) {
    /** Where the finger has carried the upper edge; outside the list when the finger is. */
    var top by mutableFloatStateOf(liftedAt)
    var isReleased by mutableStateOf(false)

    /** 1 while the row is held. After that it runs down to 0 and takes the row home. */
    val hold = Animatable(1f)
}

/**
 * Lets a person put the rows of a list in another order. One row at a time is lifted and follows
 * the finger. The list learns of every place the row passes, so the others make room and their
 * numbers change while it is still in the air.
 */
@Stable
internal class ReorderState(
    private val window: RowWindow,
    private val edgeZone: Float,
    private val fastestScroll: Float,
    private val onPass: () -> Unit = {},
) {
    private val rows = mutableMapOf<Any, RowPlacement>()
    private var places: Map<Any, Int> = emptyMap()
    private var allowed: IntRange = IntRange.EMPTY
    private var onMove: (Int, Int) -> Unit = { _, _ -> }
    private var held by mutableStateOf<HeldRow?>(null)

    fun isHeld(key: Any): Boolean = held?.let { it.key == key && !it.isReleased } == true

    /** Held, or still on its way from the finger to its place; it is drawn above the others. */
    fun isAloft(key: Any): Boolean = held?.key == key

    fun add(key: Any, placement: RowPlacement) {
        rows[key] = placement
    }

    fun remove(key: Any, placement: RowPlacement) {
        rows.remove(key, placement)
    }

    /** Takes what the list shows now. Answers whether these are the same rows in another order. */
    fun update(places: Map<Any, Int>, allowed: IntRange, onMove: (Int, Int) -> Unit): Boolean {
        val isReordered = places != this.places && places.keys == this.places.keys
        this.places = places
        this.allowed = allowed
        this.onMove = onMove
        return isReordered
    }

    /** Takes a row in the hand, unless another finger holds one already. */
    fun lift(key: Any): Boolean {
        if (rowInHand() != null) return false
        val placement = rows[key] ?: return false
        val place = places[key] ?: return false
        // A row caught again on its way home is taken from where it is.
        held = HeldRow(key, placement, liftedAt = placement.top + offsetOf(key), place = place)
        return true
    }

    fun drag(key: Any, pixels: Float) {
        val row = rowInHand()?.takeIf { it.key == key } ?: return
        row.top += pixels
        follow(row)
    }

    fun drop(key: Any) {
        rowInHand()?.takeIf { it.key == key }?.isReleased = true
    }

    /** Moves a row by one place with no finger on it, as its buttons and a screen reader do. */
    fun nudge(key: Any, by: Int) {
        val place = places[key] ?: return
        if (place !in allowed || place + by !in allowed || !lift(key)) return
        onMove(place, place + by)
        drop(key)
    }

    /** How far from its place in the list a row is drawn. To be read while drawing. */
    fun offsetOf(key: Any): Float {
        val row = held?.takeIf { it.key == key } ?: return 0f
        return (topOf(row) - row.placement.top) * row.hold.value
    }

    /** Runs the list on under a row that is held at its edge. */
    fun scrollFor(seconds: Float) {
        val row = rowInHand() ?: return
        window.scrollBy(speed() * seconds)
        follow(row)
    }

    /** Scrolls at the edges and takes released rows home, for as long as the list is shown. */
    suspend fun run(): Unit = coroutineScope {
        launch { snapshotFlow { speed().sign }.collectLatest { if (it != 0f) keepScrolling() } }
        launch { snapshotFlow { held?.takeIf(HeldRow::isReleased) }.collectLatest { row -> row?.let { settle(it) } } }
    }

    private fun rowInHand(): HeldRow? = held?.takeUnless(HeldRow::isReleased)

    /** A held row stays inside the window however far the finger goes, or where it was lifted. */
    private fun topOf(row: HeldRow): Float =
        row.top.coerceIn(minOf(0f, row.liftedAt), maxOf(window.height - row.placement.height, row.liftedAt))

    /** Tells the list when the held row has passed others. */
    private fun follow(row: HeldRow) {
        // The rows still lie in the order that was last shown, which a quick finger can be ahead of.
        val from = places[row.key] ?: return
        val others = window.slots(places).filter { it.place != from }
        val place = placeOfHeldRow(from, topOf(row), row.placement.height, others, allowed)
        if (place == row.place) return
        onMove(row.place, place)
        row.place = place
        onPass()
    }

    private fun speed(): Float {
        val row = rowInHand() ?: return 0f
        val top = topOf(row)
        val speed = edgeSpeed(top, row.placement.height, window.height, row.top - row.liftedAt, edgeZone, fastestScroll)
        val isAtItsLimit = when {
            speed < 0f -> row.place <= allowed.first && row.placement.top >= top
            speed > 0f -> row.place >= allowed.last && row.placement.top <= top
            else -> true
        }
        return if (isAtItsLimit || !window.canScroll(forward = speed > 0f)) 0f else speed
    }

    private suspend fun keepScrolling() {
        var before = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                scrollFor((now - before) / NANOS_PER_SECOND)
                before = now
            }
        }
    }

    private suspend fun settle(row: HeldRow) {
        coroutineScope {
            launch { row.hold.animateTo(0f, Motion.spatial()) }
            launch {
                repeat(FRAMES_UNTIL_LAID_OUT) { withFrameNanos {} }
                row.placement.show()
            }
        }
        if (held === row) held = null
    }
}
