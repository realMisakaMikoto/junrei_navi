package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.onOneLine
import cn.anitabi.navigator.core.navigation.startComingLast
import cn.anitabi.navigator.core.navigation.wayFrom
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.RouteTextCopy

/** What navigation says at one moment, on the screen and aloud. */
internal data class NavigationSentence(
    val shown: String,
    /** Null while there is nothing new to hear. */
    val spoken: String? = shown,
    /** Something has happened. It is heard to the end, however soon the next sentence is due. */
    val isNews: Boolean = false,
)

/** How the words of a walk begin that tell no way; the name of where it leads tells more. */
private val WORDS_WITHOUT_A_WAY = listOf("步行至", "步行到", "步行前往", RouteTextCopy.WALK_ON)

internal fun navigationSentence(plan: TourPlan, update: NavigationUpdate): NavigationSentence {
    val progress = update.progress
    return when (progress.state) {
        NavigationState.PLANNED -> silent(ExternalMapCopy.READY)
        NavigationState.NAVIGATING -> if (plan.mode == TravelMode.TRANSIT) {
            transitSentence(plan, progress.legIndex, progress.stepIndex)
        } else {
            roadSentence(plan, update)
        }
        NavigationState.ARRIVING -> endOfLegSentence(plan, progress)
        // The arrival itself was told a second ago.
        NavigationState.DWELLING -> silent(NavigationCopy.arrivedAt(placeOfStay(plan, progress)))
        NavigationState.NEXT_STOP -> goingOnSentence(plan, progress)
        NavigationState.COMPLETED -> news(NavigationCopy.finished(plan, progress))
        NavigationState.ENDED -> silent(NavigationCopy.ENDED)
    }
}

private fun silent(shown: String) = NavigationSentence(shown, spoken = null)

private fun news(text: String) = NavigationSentence(text, isNews = true)

private fun roadSentence(plan: TourPlan, update: NavigationUpdate): NavigationSentence {
    if (update.confirmingPosition) return silent("正在确认位置")
    val way = plan.wayFrom(update.progress.legIndex)
    val guidance = update.guidance
    // A route knows no more of the place than that it is the destination.
    val words = guidance?.spoken(arrival = GuidanceCopy.arriveAt(plan.goalOf(way))) ?: update.instruction
    val shown = words.ifBlank { headingFor(plan, way) }
    // Only a position tells how far the turn is, and its words alone would have it made right here.
    val isTurnSomewhere = guidance != null && guidance.isInstructionAhead && guidance.distanceMeters == null
    return NavigationSentence(shown, spoken = shown.takeUnless { isTurnSomewhere })
}

/** A ride, or a walk between rides with a step for every turn. One that came in several legs would still be told as one. */
private fun transitSentence(plan: TourPlan, legIndex: Int, stepIndex: Int): NavigationSentence {
    val way = plan.wayFrom(legIndex)
    val leg = way.firstOrNull() ?: return silent(NavigationCopy.FINISHED)
    if (leg.isRide) return rideSentence(leg.transit)
    val goal = plan.walkGoalOf(way)
    val isTaxi = leg.mode == TravelMode.DRIVE
    val gates = plan.walkGates(legIndex)
    val toGoal = if (isTaxi) GuidanceCopy.taxiTo(goal) else
        (listOf(GuidanceCopy.walkTo(goal)) + gates).joinToString("，")
    val words = onOneLine(leg.steps.getOrNull(stepIndex)?.instruction.orEmpty())
    val isBeginning = stepIndex == 0 && !plan.goesOnWithWalk(legIndex)
    return when {
        isTaxi || words.isBlank() || WORDS_WITHOUT_A_WAY.any(words::startsWith) ->
            NavigationSentence(toGoal, spoken = toGoal.takeIf { isBeginning })
        isBeginning -> NavigationSentence(words, spoken = "$toGoal，$words")
        else -> NavigationSentence(words)
    }
}

private fun TourPlan.goesOnWithWalk(legIndex: Int): Boolean {
    val before = legs.getOrNull(legIndex - 1) ?: return false
    return !before.isRide && before.mode == legs[legIndex].mode && before.destinationPointId == null
}

private fun rideSentence(ride: TransitLegDetails?): NavigationSentence {
    if (ride?.cancelled == true) return news(NavigationCopy.CANCELLED)
    return NavigationSentence(
        NavigationMessageCopy.ride(
            line = ride?.line?.takeIf(String::isNotBlank),
            direction = ride?.direction?.takeIf(String::isNotBlank),
            stop = ride?.arrivalStop?.takeIf(String::isNotBlank),
        ),
    )
}

/** At a place, back at the start, or at the station to get off at. The end of a walk speaks for itself. */
private fun endOfLegSentence(plan: TourPlan, progress: NavigationProgress): NavigationSentence {
    val leg: TourLeg = plan.legs.getOrNull(progress.legIndex) ?: return silent(NavigationCopy.FINISHED)
    return when {
        leg.destinationPointId != null -> news(NavigationCopy.arrivedAt(plan.goalOf(listOf(leg))))
        progress.legIndex >= plan.legs.lastIndex -> news(NavigationMessageCopy.BACK_AT_START)
        leg.isRide -> news(NavigationMessageCopy.getOffAt(leg.transit?.arrivalStop?.takeIf(String::isNotBlank)))
        else -> transitSentence(plan, progress.legIndex, progress.stepIndex).copy(spoken = null)
    }
}

/** The next leg begins in a second and has its own words. Only leaving a place is told by itself. */
private fun goingOnSentence(plan: TourPlan, progress: NavigationProgress): NavigationSentence {
    val nextLeg = progress.legIndex + 1
    val way = plan.wayFrom(nextLeg)
    // A stay that was reopened after the app was closed has no leg of its own.
    val leavesPlace = progress.legIndex < 0 || plan.legs.getOrNull(progress.legIndex)?.destinationPointId != null
    return when {
        way.isEmpty() -> plan.placeName(plan.startComingLast(progress)?.id)?.let { news(GuidanceCopy.headTo(it)) }
            ?: silent(NavigationCopy.FINISHED)
        leavesPlace -> news(headingFor(plan, way))
        else -> transitSentence(plan, nextLeg, stepIndex = 0).copy(spoken = null)
    }
}

private fun headingFor(plan: TourPlan, way: List<TourLeg>): String =
    plan.placeName(way.lastOrNull()?.destinationPointId)?.let(GuidanceCopy::headTo) ?: NavigationCopy.BACK_TO_START

/** The place at the end of the leg, or the one reached last when the stay was reopened and has no leg. */
private fun placeOfStay(plan: TourPlan, progress: NavigationProgress): String {
    val id = plan.legs.getOrNull(progress.legIndex)?.destinationPointId ?: progress.completedPointIds.lastOrNull()
    return plan.placeName(id) ?: GuidanceCopy.START
}
