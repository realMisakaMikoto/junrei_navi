package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy

/** Ends the key of a hint once its turn is close by, see [NavigationUpdate.announcementKey]. */
internal const val NEAR_TURN_MARK = ":near"

/** The length of the whole way in the middle of AMap's words for it, as in "沿人民路步行300米右转". */
private val LENGTH_OF_THE_WAY = Regex("(步行|骑行|行驶)[0-9.]+(米|公里|千米)")

/** The next thing to do on a road. */
data class Guidance(
    /** Null when the route service named no turn that is known; the words still tell it. */
    val turn: TurnKind?,
    val instruction: String,
    /** How far away it is; null without a position. */
    val distanceMeters: Double?,
    /** What follows right after it. */
    val then: TurnKind? = null,
    /** False when [instruction] is about a turn the user is already making. */
    val isInstructionAhead: Boolean = true,
    /** How long the way is that [instruction] tells up to the turn, as AMap's words do; null when it tells the turn alone. */
    val wayMeters: Double? = null,
) {
    /** The turn in the route service's own words; empty when it has none. */
    val turnWords: String get() = instructionLines(instruction).firstOrNull().orEmpty()

    /** [turnWords] beside [distanceMeters]: that is how far it still is, so the length of the whole way is left out. */
    val turnWordsAfterDistance: String
        get() = if (wayMeters == null) turnWords else turnWords.replace(LENGTH_OF_THE_WAY, "$1，").removeSuffix("，")

    /** What else there is to know, as roadworks or the side of the road the place is on. */
    val moreWords: List<String> get() = instructionLines(instruction).drop(1)

    /** What to do at the turn itself; null when there are only words for the whole way to it. [arrival] tells that the place is reached. */
    internal fun atTurn(arrival: String): String? = when {
        turn == TurnKind.ARRIVE -> arrival
        wayMeters == null && turnWords.isNotEmpty() -> turnWords
        else -> turn?.let(GuidanceCopy::turn)
    }

    /**
     * One sentence for the voice. Words for a whole way hold its length and are right at its
     * beginning; further on only the turn is still ahead. What else there is to know is on the
     * screen, and only told with the last turn: then it says where to look for the place.
     */
    internal fun spoken(arrival: String = GuidanceCopy.turn(TurnKind.ARRIVE)): String {
        if (!isInstructionAhead) return onOneLine(instruction)
        val meters = distanceMeters ?: return turnWords
        val isWholeWayAhead = wayMeters != null && meters >= wayMeters * WHOLE_WAY_SHARE
        val what = atTurn(arrival).takeUnless { isWholeWayAhead } ?: return turnWords
        return if (meters < MIN_ANNOUNCED_DISTANCE_METERS) what else NavigationMessageCopy.inDistance(CommonCopy.distance(meters), what)
    }

    private companion object {
        const val MIN_ANNOUNCED_DISTANCE_METERS = 20.0
        const val WHOLE_WAY_SHARE = 0.8
    }
}

/** The lines of what a route service says of a step. The first is what to do; Google writes the rest below it. */
private fun instructionLines(instruction: String): List<String> =
    instruction.lines().map(String::trim).filter(String::isNotEmpty)

/** All of what a route service says of a step, for where it stands or is heard as one sentence. */
internal fun onOneLine(instruction: String): String = instructionLines(instruction).joinToString("，")
