package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.hasLeft
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.reroutingWords
import cn.anitabi.navigator.navigation.withTimesThatHold
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.planner.standing
import cn.anitabi.navigator.ui.planner.times
import java.time.Instant

/** The picture at the start of the banner. */
internal sealed interface BannerSign {
    /** Null where the route service named no turn that is known. */
    data class Turn(val kind: TurnKind?) : BannerSign
    data object Walk : BannerSign
    data object Taxi : BannerSign
    data class Ride(val vehicle: TransitVehicle) : BannerSign
    data object Wait : BannerSign
}

/** A remark under what there is to do. */
internal data class BannerNote(val text: String, val isWarning: Boolean = false)

/** What the top of the map says while the user is on the way: the one thing to do next. */
internal data class NavigationBanner(
    val sign: BannerSign,
    /** How far away it is, or which ride and when; null while nothing exact is known. */
    val figure: String?,
    val text: String,
    /** What the route service adds to that, as roadworks or the side of the road the place is on. */
    val more: List<String> = emptyList(),
    /** The turn that follows right after. */
    val then: TurnKind? = null,
    val note: BannerNote? = null,
) {
    /** What there is to do, in one sentence, as "120 米后左转，然后右转". */
    val sentence: String
        get() {
            // The sign is only worth a word where the route service's own words leave it out.
            val turn = (sign as? BannerSign.Turn)?.kind?.let(GuidanceCopy::turn)?.takeUnless { it in text }
            val what = (listOfNotNull(turn, text) + more).joinToString("，")
            return listOfNotNull(withFigure(what), then?.let(GuidanceCopy::then)).joinToString("，")
        }

    /** Everything on the banner, for a screen reader. */
    val description: String get() = listOfNotNull(sentence, note?.text).joinToString("，")

    private fun withFigure(what: String): String = when {
        figure == null -> what
        // The picture of the vehicle is left out of what is read aloud, so its word takes its place.
        sign is BannerSign.Ride -> listOfNotNull(sign.vehicle.wordBeside(figure), figure).joinToString(" ") + "，$what"
        // A walk is under way already; the figure is how long it still is, not how far off it begins.
        sign == BannerSign.Walk || sign == BannerSign.Taxi -> "$what，$figure"
        else -> GuidanceCopy.inDistance(figure, what)
    }
}

/** In these states the user is on the way; at a place the card says everything. */
private val BANNER_STATES = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP)

/**
 * The banner for a trip the app guides itself, or null when there is nothing to do next: at a
 * place, when the trip is over or waits, and when a map app guides. [problem] is what went wrong
 * a moment ago; the card keeps it for longer. A ride that does not leave today says its day.
 */
internal fun navigationBanner(
    plan: TourPlan,
    state: NavigationRuntimeState,
    problem: String? = null,
    now: Instant = Instant.now(),
): NavigationBanner? {
    if (!state.isRunning || plan.externalMap != null || state.progress?.state !in BANNER_STATES) return null
    val banner = when {
        // Until the first route has come, the state's own words say what the trip waits for.
        plan.legs.isEmpty() -> NavigationBanner(BannerSign.Wait, null, state.instruction.ifBlank { CommonCopy.LOADING })
        plan.mode == TravelMode.TRANSIT && state.guidance != null -> roadBanner(plan, state)
        plan.mode == TravelMode.TRANSIT -> transitBanner(plan, state, now).let { banner ->
            state.rideProgress?.takeIf { it.onBoard }?.let { banner.copy(text = it.label) } ?: banner
        }
        state.isRerouting -> return NavigationBanner(BannerSign.Wait, null, reroutingWords(plan, state.progress))
        else -> roadBanner(plan, state)
    }
    val waiting = NavigationCopy.WAITING_FOR_LOCATION.takeIf { state.currentLocation == null }
    val note = problem?.let { BannerNote(it, isWarning = true) }
        ?: banner.note
        ?: (positionNotice(plan, state) ?: waiting)?.takeUnless { it == banner.text }?.let { BannerNote(it) }
    return banner.copy(note = note)
}

private fun roadBanner(plan: TourPlan, state: NavigationRuntimeState): NavigationBanner {
    val place = headedForName(plan, state) ?: GuidanceCopy.START
    val guidance = state.guidance?.takeIf { state.progress?.state == NavigationState.NAVIGATING }
    if (guidance == null) {
        return when (state.progress?.state) {
            NavigationState.ARRIVING -> NavigationBanner(BannerSign.Turn(TurnKind.ARRIVE), null, GuidanceCopy.arriveAt(place))
            NavigationState.NEXT_STOP -> NavigationBanner(BannerSign.Turn(null), null, GuidanceCopy.headTo(place))
            else -> NavigationBanner(BannerSign.Turn(null), null, state.instruction.ifBlank { GuidanceCopy.headTo(place) })
        }
    }
    // An old position no longer says how far the turn is.
    val figure = guidance.distanceMeters?.takeUnless { state.isLocationStale }?.let(CommonCopy::distance)
    val words = if (figure == null) guidance.turnWords else guidance.turnWordsAfterDistance
    return NavigationBanner(
        sign = BannerSign.Turn(guidance.turn),
        figure = figure,
        text = if (guidance.turn == TurnKind.ARRIVE) GuidanceCopy.arriveAt(place) else words.ifEmpty { guidance.turnInWords() },
        more = guidance.moreWords,
        then = guidance.then,
    )
}

private fun Guidance.turnInWords(): String = turn?.let(GuidanceCopy::turn) ?: GuidanceCopy.UNKNOWN_TURN

private fun transitBanner(plan: TourPlan, state: NavigationRuntimeState, now: Instant): NavigationBanner {
    val part = plan.legsToNextPlace(activeLegIndex(plan, state))
    val leg = part.firstOrNull() ?: return NavigationBanner(BannerSign.Wait, null, CommonCopy.LOADING)
    if (!leg.isRide()) return walkBanner(plan, state, part, now)
    // Now and then a service only says that there is a ride. It is still not a walk.
    val ride = leg.transit?.withTimesThatHold(state, now)
    val departure = ride?.times(now)?.departure?.let(GuidanceCopy::departs)
    return NavigationBanner(
        sign = BannerSign.Ride(leg.vehicle()),
        figure = listOfNotNull(leg.rideName(), departure).joinToString(" · "),
        text = GuidanceCopy.ride(ride?.towards(), ride?.rideLength(), ride?.arrivalStop ?: NavigationCopy.ARRIVAL_STOP),
        note = ride?.let { if (it.cancelled) BannerNote(NavigationCopy.CANCELLED, isWarning = true) else it.trouble(now, isOnBoard = isOnBoard(it, now)) },
    )
}

/** Before it leaves only the departure counts, and from then on when it gets there. */
private fun isOnBoard(ride: TransitLegDetails, now: Instant): Boolean = ride.hasLeft(now.toEpochMilli())

/** What is wrong with a ride that runs: that it is late, and otherwise what the railway says about its line. */
private fun TransitLegDetails.trouble(now: Instant, isOnBoard: Boolean): BannerNote? {
    val words = standing(now, isOnBoard)?.takeIf { it.isTrouble }?.words ?: notices.firstOrNull { it.warnsAboutRide }?.title
    return words?.let { BannerNote(it, isWarning = true) }
}

/** On foot or by taxi to where the next thing begins. [part] is the way to the next place, from here on. */
private fun walkBanner(plan: TourPlan, state: NavigationRuntimeState, part: List<TourLeg>, now: Instant): NavigationBanner {
    val goal = goalOf(plan, part)
    val meters = navigationGlance(plan, state)?.distanceMeters?.takeUnless { state.isLocationStale }
    val figure = meters?.let(CommonCopy::walkingDistance)
    // Whoever hurries to a train wants to know that it is late.
    val note = part.firstNotNullOfOrNull(TourLeg::transit)?.withTimesThatHold(state, now)?.trouble(now, isOnBoard = false)
    return if (part.first().mode == TravelMode.DRIVE) {
        NavigationBanner(BannerSign.Taxi, figure, GuidanceCopy.taxiTo(goal), note = note)
    } else {
        NavigationBanner(BannerSign.Walk, figure, GuidanceCopy.walkTo(goal), note = note)
    }
}
