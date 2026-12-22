package cn.anitabi.navigator.ui.sheet

import cn.anitabi.navigator.ui.discovery.PanelDetent
import kotlin.math.abs

/** Pixel heights of the three card stages for one layer in one window size. */
data class SheetHeights(val compact: Float, val medium: Float, val expanded: Float) {
    fun of(detent: PanelDetent): Float = when (detent) {
        PanelDetent.COLLAPSED -> compact
        PanelDetent.HALF -> medium
        PanelDetent.EXPANDED -> expanded
    }

    fun nearest(height: Float): PanelDetent = PanelDetent.entries.minBy { abs(of(it) - height) }

    fun clamp(height: Float): Float = height.coerceIn(compact, expanded)
}

/**
 * Pure stage math for the bottom card, kept free of Compose so it is unit tested.
 * Stage heights come from the window and from the card's own header and footer, never from the
 * map, which keeps "viewport -> card height -> map padding" from feeding back into itself.
 */
object SheetStages {
    /** The neighbouring stage in [direction] (+1 taller, -1 shorter), or [from] at either end. */
    fun step(from: PanelDetent, direction: Int): PanelDetent =
        PanelDetent.entries[(from.ordinal + direction).coerceIn(0, PanelDetent.entries.lastIndex)]

    /** Space left above an expanded card so a strip of map stays visible. */
    const val EXPANDED_TOP_GAP_DP = 56f

    /** Fling speed (px/s) above which the card moves one stage in the fling direction. */
    const val FLING_VELOCITY_PX = 1_200f

    /**
     * [compactContent] is what the smallest card shows and [mediumContent] the least a half-open
     * one has to: in large text or in a low window that can be more than its [mediumRatio] gives.
     */
    fun heights(container: Float, compactContent: Float, mediumContent: Float, mediumRatio: Float, topGap: Float): SheetHeights {
        val expanded = (container - topGap).coerceAtLeast(0f)
        val compact = compactContent.coerceIn(0f, expanded)
        val medium = (container * mediumRatio).coerceAtLeast(mediumContent).coerceIn(compact, expanded)
        return SheetHeights(compact = compact, medium = medium, expanded = expanded)
    }

    /**
     * Stage to settle on after a drag that ended at [height] with [velocity]
     * (px/s, positive when the card is growing).
     */
    fun settle(from: PanelDetent, height: Float, velocity: Float, heights: SheetHeights): PanelDetent {
        if (abs(velocity) >= FLING_VELOCITY_PX) {
            val order = PanelDetent.entries
            val start = heights.nearest(height).let { nearest ->
                // A fling continues from where the drag began unless the card already passed a stage.
                if (abs(heights.of(from) - height) < abs(heights.of(nearest) - height)) from else nearest
            }
            val step = if (velocity > 0) 1 else -1
            return order[(order.indexOf(start) + step).coerceIn(0, order.lastIndex)]
        }
        return heights.nearest(height)
    }

    /**
     * The part of a finger's step [dy] over the list that goes to the card before the list gets
     * any: on the way up the card opens fully first. Steps are positive downward, shares as well.
     */
    fun takenBeforeList(dy: Float, height: Float, heights: SheetHeights): Float =
        if (dy < 0f) (height - heights.expanded).coerceIn(dy, 0f) else 0f

    /** The part of what the list left over that goes to the card: a list pulled down at its top pulls the card down. */
    fun takenAfterList(dy: Float, height: Float, heights: SheetHeights): Float =
        if (dy > 0f) (height - heights.compact).coerceIn(0f, dy) else 0f
}

/** Medium-stage fraction for each card layer kind, frozen from the prototype. */
object SheetRatios {
    const val DEFAULT = 0.5f

    private val ratios = mapOf(
        "home" to 0.46f,
        "search" to 0.46f,
        "work" to 0.52f,
        "remote" to 0.52f,
        "point" to 0.56f,
        "overlap" to 0.42f,
        "trip" to 0.52f,
        "trips" to 0.52f,
        "shown" to 0.52f,
        "planner:settings" to 0.58f,
        "planner:option" to 0.5f,
        "planner:preview" to 0.6f,
        "planner:replan" to 0.52f,
        "saved" to 0.52f,
        // Navigation keeps its actions pinned under the stop list, so these are taller than the prototype.
        "nav:road" to 0.42f,
        "nav:transit" to 0.5f,
        "nav:stop" to 0.42f,
        "nav:external" to 0.55f,
        "nav:recover" to 0.6f,
    )

    fun of(kind: String): Float = ratios[kind] ?: DEFAULT
}
