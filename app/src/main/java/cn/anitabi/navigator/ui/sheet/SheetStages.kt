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

    fun nearest(height: Float, among: List<PanelDetent> = PanelDetent.entries): PanelDetent = among.minBy { abs(of(it) - height) }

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

    /**
     * Where a tap on the handle takes a card that stands at [from]: further open, and from its full
     * height back down. In a low window the half-open card can take all the room there is, and the
     * tap goes on to the next stage that looks different.
     */
    fun tapped(from: PanelDetent, heights: SheetHeights): PanelDetent {
        val least = heights.expanded * LEAST_STEP
        val here = heights.of(from)
        val taller = PanelDetent.entries.firstOrNull { heights.of(it) > here + least }
        return taller ?: PanelDetent.entries.lastOrNull { heights.of(it) < here - least } ?: from
    }

    /** What share of the full card two stages have to be apart for a step between them to be seen. */
    private const val LEAST_STEP = 0.05f

    /** Space left above an expanded card so a strip of map stays visible. */
    const val EXPANDED_TOP_GAP_DP = 56f

    /** How much of that space stays at least where the card needs the room, as in the smaller part of a split screen. */
    const val LEAST_TOP_GAP_DP = 24f

    /** How fast a fling carries the card on to the next stage, in dp/s: as fast as one that opens a drawer. */
    const val FLING_DP = 400f

    /** How far a slow drag carries the card before it goes on by itself, in dp: as far as Material's sheets ask for. */
    const val CARRIED_DP = 56f

    /**
     * [compactContent] is what the smallest card shows and [mediumContent] the least a half-open
     * one has to: in large text or in a low window that can be more than its [mediumRatio] gives.
     * Where it is even more than [topGap] leaves, the strip of map above the card gives way down to [leastGap].
     */
    fun heights(
        container: Float,
        compactContent: Float,
        mediumContent: Float,
        mediumRatio: Float,
        topGap: Float,
        leastGap: Float = topGap,
    ): SheetHeights {
        val gap = (container - mediumContent).coerceIn(leastGap, topGap)
        val expanded = (container - gap).coerceAtLeast(0f)
        val compact = compactContent.coerceIn(0f, expanded)
        val medium = (container * mediumRatio).coerceAtLeast(mediumContent).coerceIn(compact, expanded)
        return SheetHeights(compact = compact, medium = medium, expanded = expanded)
    }

    /**
     * Stage to settle on after a finger took the card at [from] and left it at [height] with [velocity]
     * (px/s, positive when the card is growing). A fling carries the card on to the first stage
     * ahead of it, so a long swipe from either end stops at the half-open card on its way. A slow
     * drag that has carried the card far enough goes on the way it went, and a short one ends at the
     * nearest stage. What is enough goes by the screen's [density].
     */
    fun settle(from: Float, height: Float, velocity: Float, heights: SheetHeights, density: Float): PanelDetent = when {
        velocity >= FLING_DP * density -> PanelDetent.entries.firstOrNull { heights.of(it) > height } ?: PanelDetent.EXPANDED
        velocity <= -FLING_DP * density -> PanelDetent.entries.lastOrNull { heights.of(it) < height } ?: PanelDetent.COLLAPSED
        abs(height - from) < CARRIED_DP * density -> heights.nearest(height)
        else -> heights.nearest(height, among = onTheWay(from, height, heights).ifEmpty { PanelDetent.entries })
    }

    /** The stages that lie where a drag from [from] to [height] was going, without one that looks like where it began. */
    private fun onTheWay(from: Float, height: Float, heights: SheetHeights): List<PanelDetent> {
        val least = heights.expanded * LEAST_STEP
        return PanelDetent.entries.filter { if (height > from) heights.of(it) > from + least else heights.of(it) < from - least }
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
