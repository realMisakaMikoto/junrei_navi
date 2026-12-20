package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.planner.formatTransitTime

/** The picture at the start of the banner. */
internal sealed interface BannerSign {
    /** Null where the route service named no turn that is known. */
    data class Turn(val kind: TurnKind?) : BannerSign
    data object Walk : BannerSign
    data object Ride : BannerSign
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
    /** The turn that follows right after. */
    val then: TurnKind? = null,
    val note: BannerNote? = null,
) {
    /** Everything in one sentence for a screen reader. */
    val description: String
        get() {
            // The sign is only worth a word where the route service's own words leave it out.
            val turn = (sign as? BannerSign.Turn)?.kind?.let(GuidanceCopy::turn)?.takeUnless { it in text }
            val what = listOfNotNull(turn, text).joinToString("，")
            val todo = when {
                figure == null -> what
                sign is BannerSign.Ride -> "$figure，$what"
                else -> GuidanceCopy.inDistance(figure, what)
            }
            return listOfNotNull(todo, then?.let(GuidanceCopy::then), note?.text).joinToString("，")
        }
}

/** In these states the user is on the way; at a place the card says everything. */
private val BANNER_STATES = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP)

/**
 * The banner for a trip the app guides itself, or null when there is nothing to do next: at a
 * place, when the trip is over or waits, and when a map app guides. [problem] is what went wrong
 * a moment ago; the card keeps it for longer.
 */
internal fun navigationBanner(plan: TourPlan, state: NavigationRuntimeState, problem: String? = null): NavigationBanner? {
    if (!state.isRunning || plan.externalMap != null || state.progress?.state !in BANNER_STATES) return null
    val isTransit = plan.mode == TravelMode.TRANSIT
    if (state.isRerouting && !isTransit) return NavigationBanner(BannerSign.Wait, null, NavigationCopy.REROUTING)
    val banner = if (isTransit) transitBanner(plan, state) else roadBanner(plan, state)
    val waiting = NavigationCopy.WAITING_FOR_LOCATION.takeIf { state.currentLocation == null }
    val note = problem?.let { BannerNote(it, isWarning = true) }
        ?: banner.note
        ?: (staleLocationNotice(plan, state) ?: waiting)?.let { BannerNote(it) }
    return banner.copy(note = note)
}

private fun roadBanner(plan: TourPlan, state: NavigationRuntimeState): NavigationBanner {
    val place = navigationTargetName(plan, state) ?: GuidanceCopy.START
    val guidance = state.guidance?.takeIf { state.progress?.state == NavigationState.NAVIGATING }
    if (guidance == null) {
        return when (state.progress?.state) {
            NavigationState.ARRIVING -> NavigationBanner(BannerSign.Turn(TurnKind.ARRIVE), null, GuidanceCopy.arriveAt(place))
            NavigationState.NEXT_STOP -> NavigationBanner(BannerSign.Turn(null), null, GuidanceCopy.headTo(place))
            else -> NavigationBanner(BannerSign.Turn(null), null, state.instruction.ifBlank { GuidanceCopy.headTo(place) })
        }
    }
    return NavigationBanner(
        sign = BannerSign.Turn(guidance.turn),
        // An old position no longer says how far the turn is.
        figure = guidance.distanceMeters?.takeUnless { state.isLocationStale }?.let(CommonCopy::distance),
        text = if (guidance.turn == TurnKind.ARRIVE) GuidanceCopy.arriveAt(place) else guidance.words(),
        then = guidance.then,
    )
}

private fun Guidance.words(): String = instruction.ifBlank { turn?.let(GuidanceCopy::turn) ?: GuidanceCopy.UNKNOWN_TURN }

private fun transitBanner(plan: TourPlan, state: NavigationRuntimeState): NavigationBanner {
    val leg = activeLeg(plan, state) ?: return NavigationBanner(BannerSign.Wait, null, CommonCopy.LOADING)
    val ride = leg.transit ?: return walkBanner(plan, state, leg)
    val departure = ride.departureTime?.let { GuidanceCopy.departs(formatTransitTime(it, ride.departureTimeZone)) }
    return NavigationBanner(
        sign = BannerSign.Ride,
        figure = listOfNotNull(ride.line ?: NavigationCopy.TRANSIT, departure).joinToString(" · "),
        text = GuidanceCopy.alightAt(ride.arrivalStop ?: NavigationCopy.ARRIVAL_STOP, ride.stopCount),
        note = BannerNote(NavigationCopy.CANCELLED, isWarning = true).takeIf { ride.cancelled },
    )
}

/** A walk leads to the station of the next ride, to a place, or at the end of a round trip back to its start. */
private fun walkBanner(plan: TourPlan, state: NavigationRuntimeState, leg: TourLeg): NavigationBanner {
    val next = plan.legs.getOrNull(activeLegIndex(plan, state) + 1)
    val to = placeName(plan, leg.destinationPointId)
        ?: if (next == null) GuidanceCopy.START else next.transit?.departureStop ?: NavigationCopy.DEPARTURE_STOP
    val meters = navigationGlance(plan, state)?.distanceMeters?.takeUnless { state.isLocationStale }
    val text = if (leg.mode == TravelMode.DRIVE) GuidanceCopy.headTo(to) else GuidanceCopy.walkTo(to)
    return NavigationBanner(BannerSign.Walk, meters?.let(CommonCopy::distance), text)
}
