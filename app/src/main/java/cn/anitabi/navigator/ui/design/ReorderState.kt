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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val NANOS_PER_SECOND = 1_000_000_000f

/** How long a row has to be held at an edge until the list runs as fast as it can. */
private const val SECONDS_TO_FULL_SPEED = 2f

/** By then the last move has been laid out as a rule, so the row has its new place. */
private const val FRAMES_UNTIL_LAID_OUT = 2

/** How many frames more a slow phone may take for that. */
private const val FRAMES_TO_CATCH_UP = 20

/** Whoever watches a row settle before tapping again needs less than this. */
private const val NEXT_TAP_MILLIS = 1_500L

/** The list around a held row. Every position is counted from the list's upper edge, in pixels. */
internal interface RowWindow {
    val height: Float

    /** The rows that are laid out now, of those that have a place in [places]. */
    fun slots(places: Map<Any, Int>): List<RowSlot>

    fun canScroll(forward: Boolean): Boolean

    /** Answers how far the list has gone; at its end that is less than it was asked to. */
    fun scrollBy(pixels: Float): Float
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

    override fun scrollBy(pixels: Float): Float = list.dispatchRawDelta(pixels)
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

    /** How far the list has gone because the finger went on where an edge of the window stopped the row. */
    var pushed = 0f

    /** Moved by its arrow or a screen reader, with no finger that carried it. */
    var isNudged = false

    /** Where it lay in the list when it was lifted. */
    val topBefore = placement.top

    /** 1 while the row is held. After that it runs down to 0 and takes the row home. */
    val hold = Animatable(1f)
}

/** The last tap on an arrow: the row it moved, and the middle of the row the finger was on. */
private class ArrowTap(val key: Any, val by: Int, val spot: Float)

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
    private val touchSlop: Float,
    private val onFinish: (Boolean) -> Unit = {},
    private val onPass: () -> Unit = {},
) {
    private val rows = mutableMapOf<Any, RowPlacement>()
    private var places: Map<Any, Int> = emptyMap()
    private var allowed: IntRange = IntRange.EMPTY
    private var onMove: (Int, Int) -> Unit = { _, _ -> }
    private var held by mutableStateOf<HeldRow?>(null)
    private var lastTap by mutableStateOf<ArrowTap?>(null)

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
        if (places.keys != this.places.keys) startAgainWith(places)
        this.places = places
        this.allowed = allowed
        this.onMove = onMove
        return isReordered
    }

    /** With a row more or less the others have new places, and another one lies at the spot of the last tap. */
    private fun startAgainWith(places: Map<Any, Int>) {
        forgetTap()
        val row = held ?: return
        val place = places[row.key]
        if (place == null) held = null else row.place = place
    }

    /** Takes a row in the hand, unless another finger holds one already. */
    fun lift(key: Any): Boolean {
        if (rowInHand() != null) return false
        val placement = rows[key] ?: return false
        val place = placeOf(key) ?: return false
        // A row caught again on its way home is taken from where it is.
        held = HeldRow(key, placement, liftedAt = placement.top + offsetOf(key), place = place)
        lastTap = null
        return true
    }

    fun drag(key: Any, pixels: Float) {
        val row = rowInHand()?.takeIf { it.key == key } ?: return
        row.top += pixels
        // Where an edge stops the row, the list goes the rest of the finger's way, and comes back with it.
        val beyond = row.top - topOf(row)
        row.pushed += runList(row, beyond - row.pushed)
    }

    fun drop(key: Any, completed: Boolean = true) {
        val row = rowInHand()?.takeIf { it.key == key } ?: return
        row.top = topOf(row)
        row.isReleased = true
        onFinish(completed)
    }

    /** Moves a row by one place with no finger on it, as its arrows and a screen reader do. */
    fun nudge(key: Any, by: Int) {
        val place = placeOf(key) ?: return
        if (place !in allowed || place + by !in allowed || !lift(key)) return
        onMove(place, place + by)
        rowInHand()?.let { row ->
            row.place = place + by
            row.isNudged = true
        }
        drop(key)
    }

    /**
     * Moves the row whose arrow was tapped, and the same row again with every further tap at that
     * spot. Where the list cannot run on under it, a row that it has passed lies there by then. The
     * arrow of that one would take the move back.
     */
    fun tapArrow(key: Any, by: Int) {
        val row = rows[key] ?: return
        val top = row.top + offsetOf(key)
        val moving = lastTap?.takeIf { it.by == by && it.spot in top..top + row.height }?.key ?: key
        nudge(moving, by)
        // A new one even when the row can go no further: the time until the next tap begins again.
        lastTap = ArrowTap(moving, by, spot = top + row.height / 2f)
    }

    /** From here on every arrow moves its own row again. */
    fun forgetTap() {
        lastTap = null
    }

    /** How far from its place in the list a row is drawn. To be read while drawing. */
    fun offsetOf(key: Any): Float {
        val row = held?.takeIf { it.key == key } ?: return 0f
        return (topOf(row) - row.placement.top) * row.hold.value
    }

    /** Runs the list on under a row that is held at its edge. */
    fun scrollFor(seconds: Float) {
        val row = rowInHand() ?: return
        runList(row, speed() * seconds)
    }

    /** Scrolls at the edges and takes released rows home, for as long as the list is shown. */
    suspend fun run(): Unit = coroutineScope {
        launch { snapshotFlow { speed().sign }.collectLatest { if (it != 0f) keepScrolling() } }
        launch { snapshotFlow { held?.takeIf(HeldRow::isReleased) }.collectLatest { row -> row?.let { settle(it) } } }
        launch { snapshotFlow { lastTap }.collectLatest { if (it != null) forgetTapLater() } }
    }

    private fun rowInHand(): HeldRow? = held?.takeUnless(HeldRow::isReleased)

    /** The place of a row. The one that was moved last has its new place before the list has shown it there. */
    private fun placeOf(key: Any): Int? = held?.takeIf { it.key == key }?.place ?: places[key]

    /** A held row stays inside the window however far the finger goes, or where it was lifted. */
    private fun topOf(row: HeldRow): Float =
        if (row.isReleased) row.top
        else row.top.coerceIn(minOf(0f, row.liftedAt), maxOf(window.height - row.placement.height, row.liftedAt))

    /**
     * Lets the list run under the held row, where both can go on, and answers how far it went. That
     * is the height of the row at the most, or a quick finger would run the list past the last
     * place the row can take.
     */
    private fun runList(row: HeldRow, pixels: Float): Float {
        val most = row.placement.height.toFloat()
        val gone = if (canRun(row, pixels)) {
            // The list may contain settings after the stops or a summary above them. Several
            // moves can arrive before the new placements, so stop at the live end of the rows.
            val forward = pixels > 0f
            val end = if (forward) allowed.last else allowed.first
            val slot = window.slots(places).firstOrNull { it.place == end }
            val step = pixels.coerceIn(-most, most)
            val limited = when {
                slot == null -> step
                forward -> (slot.top + slot.height - window.height).coerceIn(0f, step)
                else -> slot.top.coerceIn(step, 0f)
            }
            if (limited != 0f) window.scrollBy(limited) else 0f
        } else 0f
        follow(row)
        return gone
    }

    /** Whether the list goes on that way and the row has not come to the last place it can take there. */
    private fun canRun(row: HeldRow, pixels: Float): Boolean {
        val top = topOf(row)
        val isAtItsLimit = when {
            pixels < 0f -> row.place <= allowed.first && row.placement.top >= top
            pixels > 0f -> row.place >= allowed.last && row.placement.top <= top
            else -> true
        }
        return !isAtItsLimit && window.canScroll(forward = pixels > 0f)
    }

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
        val way = row.top - row.liftedAt
        // A resting finger moves as well, only never far.
        val travelled = way - way.coerceIn(-touchSlop, touchSlop)
        val speed = edgeSpeed(topOf(row), row.placement.height, window.height, travelled, edgeZone, fastestScroll)
        return if (canRun(row, speed)) speed else 0f
    }

    /** Slow at first: a row that is only pushed a little past the edge is not to pass one place after another. */
    private suspend fun keepScrolling() {
        val began = withFrameNanos { it }
        var before = began
        while (true) {
            withFrameNanos { now ->
                val pace = ((now - began) / NANOS_PER_SECOND / SECONDS_TO_FULL_SPEED).coerceAtMost(1f)
                scrollFor((now - before) / NANOS_PER_SECOND * pace * pace)
                before = now
            }
        }
    }

    private suspend fun settle(row: HeldRow) {
        if (row.isNudged) stayUnderFinger(row) else glideHome(row)
        if (held === row) held = null
    }

    private suspend fun glideHome(row: HeldRow) = coroutineScope {
        launch { row.hold.animateTo(0f, Motion.spatial()) }
        launch {
            repeat(FRAMES_UNTIL_LAID_OUT) { withFrameNanos {} }
            row.placement.show()
        }
    }

    /**
     * Takes the list to the row instead of the row to its new place, as far as the list goes. So
     * the row still lies under the finger that has tapped its arrow. It glides the rest of the way.
     */
    private suspend fun stayUnderFinger(row: HeldRow) {
        repeat(FRAMES_UNTIL_LAID_OUT) { withFrameNanos {} }
        repeat(FRAMES_TO_CATCH_UP) { if (row.placement.top == row.topBefore) withFrameNanos {} }
        val way = row.placement.top - row.top
        var left = 1f
        row.hold.animateTo(0f, Motion.spatial()) {
            row.top -= window.scrollBy((left - value) * way)
            left = value
        }
        // One that an edge has cut may lie there no better than before.
        row.placement.show()
    }

    private suspend fun forgetTapLater() {
        delay(NEXT_TAP_MILLIS)
        forgetTap()
    }
}
