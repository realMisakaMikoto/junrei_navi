package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.navigation.hasLeft
import cn.anitabi.navigator.core.navigation.isDue
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.startComingLast
import cn.anitabi.navigator.core.navigation.wayFrom
import cn.anitabi.navigator.core.navigation.withTimesThatHold
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.navigation.PlaceClock
import cn.anitabi.navigator.ui.navigation.activeLegIndex
import cn.anitabi.navigator.ui.navigation.headedForName
import cn.anitabi.navigator.ui.navigation.navigationGlance
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.planner.times
import java.time.Instant

/** What the notification of a trip under way says, and what it offers. */
internal data class NavigationNotice(
    /** What to do next, with how far off or at what time that is. */
    val title: String,
    /** The place it leads to and how many are reached; null before the trip is known and once it is over. */
    val text: String? = null,
    /** Which way to walk, or where the ride goes: more than a glance needs, so it shows in the opened notification. */
    val words: String? = null,
    /** What went wrong and still holds. It takes the place of [text] until the notification is opened. */
    val problem: String? = null,
    /** The label of the button that leads on from a place; null on the way. */
    val goOnLabel: String? = null,
    val canEnd: Boolean = false,
) {
    /** The buttons, in their order. They stand close together, so each lies somewhere else once one of them comes or goes. */
    val buttons: List<String> get() = listOfNotNull(goOnLabel, NavigationCopy.END_NOW.takeIf { canEnd })

    /** What stands under the title of the closed notification, which cuts a long name off. */
    val closed: String? get() = problem ?: text

    /** A title has one line on many phones, also in the opened notification. One that is longer changes places with [text] there. */
    private val isTitleCutOff: Boolean get() = text != null && title.length > TITLE_LINE

    /** The title of the opened notification. */
    val openedTitle: String get() = text?.takeIf { isTitleCutOff } ?: title

    /** What stands under [openedTitle]. */
    val opened: String? get() {
        val parts = if (isTitleCutOff) listOfNotNull(problem, title, words) else listOfNotNull(problem, words, text)
        return parts.joinToString("\n").ifEmpty { null }
    }

    private companion object {
        /** So many Chinese characters fit into the title at the usual size of text. */
        const val TITLE_LINE = 20
    }
}

/** The user is between two places in these states. */
private val ON_THE_WAY_STATES = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP)

/** Before guidance runs: what the app is busy with, and of which trip as soon as [state] is about it. */
internal fun preparingNotice(state: NavigationRuntimeState): NavigationNotice {
    val plan = state.plan?.takeIf { state.isPreparing } ?: return NavigationNotice(NavigationMessageCopy.PREPARING)
    return NavigationNotice(
        title = state.instruction.ifBlank { NavigationMessageCopy.PREPARING },
        text = state.progress?.let { placeLine(plan, state, it) },
        canEnd = true,
    )
}

/**
 * While guidance runs: the turn, the walk or the ride ahead, as on top of the map. At a place, and
 * when something has just happened, it is what the app says of that, the [sentence] of the moment.
 */
internal fun navigationNotice(
    plan: TourPlan,
    state: NavigationRuntimeState,
    sentence: NavigationSentence,
    clock: PlaceClock = PlaceClock(),
    now: Instant = Instant.now(),
): NavigationNotice {
    val progress = state.progress ?: return preparingNotice(state)
    val title = titleOf(plan, state, sentence, clock, now)
    if (progress.isOver) return NavigationNotice(title)
    return NavigationNotice(
        title = title,
        text = placeLine(plan, state, progress),
        words = sentence.shown.takeIf { plan.mode == TravelMode.TRANSIT && !title.startsWith(it) },
        problem = state.errorMessage,
        goOnLabel = when {
            progress.state != NavigationState.DWELLING -> null
            isAtLastPlace(plan, progress) -> NavigationCopy.FINISH
            else -> NavigationCopy.GO_ON
        },
        canEnd = true,
    )
}

private fun titleOf(plan: TourPlan, state: NavigationRuntimeState, sentence: NavigationSentence, clock: PlaceClock, now: Instant): String {
    val way = plan.wayFrom(activeLegIndex(plan, state))
    val leg = way.firstOrNull()
    return when {
        leg == null || sentence.isNews || state.progress?.state !in ON_THE_WAY_STATES -> sentence.shown
        plan.mode != TravelMode.TRANSIT ->
            if (state.isRerouting) reroutingWords(plan, state.progress) else turnAhead(plan, state, way, sentence)
        leg.isRide -> rideAhead(leg, state.hasOldTimes, clock, now)
        else -> walkAhead(plan, state, way, clock, now)
    }
}

/** "120 米后左转". An old position does not tell how far it is, and words for a whole way hold its length themselves. */
private fun turnAhead(plan: TourPlan, state: NavigationRuntimeState, way: List<TourLeg>, sentence: NavigationSentence): String {
    val what = state.guidance?.atTurn(arrival = GuidanceCopy.arriveAt(plan.goalOf(way))) ?: return sentence.shown
    val meters = state.guidance.distanceMeters?.takeUnless { state.isLocationStale } ?: return what
    return GuidanceCopy.inDistance(CommonCopy.distance(meters), what)
}

/**
 * Where to walk, or where to have the taxi go. What counts then is when the ride leaves there. Without
 * one, and when it is gone already, it is how far the way is.
 */
private fun walkAhead(plan: TourPlan, state: NavigationRuntimeState, way: List<TourLeg>, clock: PlaceClock, now: Instant): String {
    val goal = plan.walkGoalOf(way)
    val words = if (way.first().mode == TravelMode.DRIVE) GuidanceCopy.taxiTo(goal) else GuidanceCopy.walkTo(goal)
    val meters = navigationGlance(plan, state)?.distanceMeters?.takeUnless { state.isLocationStale }
    val distance = meters?.let(CommonCopy::distance)
    val ride = way.rideToCatch()?.withTimesThatHold(state.hasOldTimes, now.toEpochMilli())
    val departure = ride?.departure(clock, now)
    val figure = if (ride?.hasLeft(now.toEpochMilli()) == true) distance ?: departure else departure ?: distance
    return listOfNotNull(words, figure).joinToString(" · ")
}

/**
 * What to get on and when it leaves, with the day where that is not today. Once it has left, where to
 * get off and when it gets there, unless it is late already. Without a time that holds, the line and
 * the station.
 */
private fun rideAhead(leg: TourLeg, hasOldTimes: Boolean, clock: PlaceClock, now: Instant): String {
    val ride = leg.transit?.withTimesThatHold(hasOldTimes, now.toEpochMilli())
    val stop = ride?.arrivalStop?.takeIf(String::isNotBlank)?.let { GuidanceCopy.ride(towards = null, length = null, stop = it) }
    val parts = if (stop != null && ride.hasLeft(now.toEpochMilli())) {
        val arrival = ride.takeUnless { it.isDue(now.toEpochMilli()) }?.times(now)?.arrival
        listOf(stop, arrival?.let { clock.named(NavigationCopy.arrival(it), now) })
    } else {
        listOf(leg.rideName(), ride?.departure(clock, now) ?: stop)
    }
    return parts.filterNotNull().joinToString(" · ")
}

private fun TransitLegDetails.departure(clock: PlaceClock, now: Instant): String? =
    times(now).departure?.let { clock.named(GuidanceCopy.departs(it), now) }

/** The ride at the end of this walk or taxi. A walk to a taxi leads to that first, and one that does not run is not to be caught. */
private fun List<TourLeg>.rideToCatch(): TransitLegDetails? {
    val next = firstOrNull { it.isRide || it.mode != first().mode }
    if (first().mode == TravelMode.WALK && next?.mode == TravelMode.DRIVE) return null
    return firstOrNull(TourLeg::isRide)?.transit?.takeUnless(TransitLegDetails::cancelled)
}

/** The next place and how many are reached. */
private fun placeLine(plan: TourPlan, state: NavigationRuntimeState, progress: NavigationProgress): String {
    val next = when {
        isAtLastPlace(plan, progress) -> NavigationCopy.LAST_STOP
        else -> headedForName(plan, state)?.let(NavigationCopy::nextStop) ?: NavigationCopy.BACK_TO_START
    }
    return "$next · ${NavigationCopy.progress(plan.reachedCount(progress), plan.selectedPoints.size)}"
}

/** A trip that still waits for its route has no legs, and more places to go to. A start left out comes last. */
private fun isAtLastPlace(plan: TourPlan, progress: NavigationProgress): Boolean =
    progress.state == NavigationState.DWELLING && plan.legs.isNotEmpty() && progress.legIndex >= plan.legs.lastIndex &&
        plan.startComingLast(progress) == null
