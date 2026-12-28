package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.core.navigation.LEG_BEHIND_STATES
import cn.anitabi.navigator.core.navigation.isRouteUsedUp
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.legAhead
import cn.anitabi.navigator.core.navigation.startComingLast
import cn.anitabi.navigator.core.navigation.legEndsByTimetable
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.mayBeAwayAgain
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.planner.withDay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.roundToLong

private const val SECONDS_PER_MINUTE = 60L

/** The user is on the way in these states; while dwelling at a place nothing waits for a position. */
private val ON_THE_WAY_STATES = setOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP)

/** Which card and background the navigation screen shows. [key] picks the card's medium height. */
internal enum class NavigationKind(val key: String, val defaultDetent: PanelDetent) {
    /** Turn-by-turn guidance on the route map: the map is what counts, so the card stays small. */
    ROAD("nav:road", PanelDetent.COLLAPSED),
    TRANSIT("nav:transit", PanelDetent.HALF),

    /** The user is at a place; the card leads on to the next one. */
    AT_STOP("nav:stop", PanelDetent.HALF),

    /** A map app guides each leg; the route map only shows where the stops are. */
    EXTERNAL("nav:external", PanelDetent.HALF),

    /** A saved tour waiting for its route: no map is created and the card opens fully. */
    RECOVER("nav:recover", PanelDetent.EXPANDED),
}

internal fun navigationKind(plan: TourPlan, state: NavigationRuntimeState): NavigationKind = when {
    plan.externalMap != null -> NavigationKind.EXTERNAL
    plan.legs.isEmpty() && !state.isRunning -> NavigationKind.RECOVER
    // A trip taken up again during a stay begins with that place, not with a road it is not on.
    state.isInHand && state.progress?.state == NavigationState.DWELLING -> NavigationKind.AT_STOP
    plan.mode == TravelMode.TRANSIT -> NavigationKind.TRANSIT
    else -> NavigationKind.ROAD
}

/**
 * How far the card is open until the user moves it. A road trip that is not under way has news
 * instead of turns, and the small card has no room for them. In an [isLow] window the buttons stand
 * among the rest of the card, which opens fully to show them unless the banner needs that room.
 */
internal fun defaultDetent(kind: NavigationKind, isRunning: Boolean, isLow: Boolean = false): PanelDetent {
    val hasBanner = isRunning && (kind == NavigationKind.ROAD || kind == NavigationKind.TRANSIT)
    return when {
        isLow && !hasBanner -> PanelDetent.EXPANDED
        kind == NavigationKind.ROAD && !isRunning -> PanelDetent.HALF
        kind == NavigationKind.TRANSIT && isRunning && !isLow -> PanelDetent.COLLAPSED
        else -> kind.defaultDetent
    }
}

/** True when the in-app transit timeline belongs on the card. */
internal fun hasTransitJourney(plan: TourPlan): Boolean =
    plan.mode == TravelMode.TRANSIT && plan.legs.isNotEmpty() && plan.externalMap == null

/**
 * The leg the screen is about. One who leaves a place is already on the way to the next, and a trip
 * that was stopped at a place goes on to the next as well.
 */
internal fun activeLegIndex(plan: TourPlan, state: NavigationRuntimeState): Int {
    val progress = state.progress ?: return 0
    val isLeaving = plan.externalMap == null && progress.state == NavigationState.NEXT_STOP
    val index = if (isLeaving || progress.state == NavigationState.PLANNED) plan.legAhead(progress) else progress.legIndex
    return if (index <= plan.legs.lastIndex) index else progress.legIndex
}

internal fun activeLeg(plan: TourPlan, state: NavigationRuntimeState): TourLeg? = plan.legs.getOrNull(activeLegIndex(plan, state))

/** Where that leg leads. Behind the last one only a start that was left out is still to come. */
internal fun navigationTargetId(plan: TourPlan, state: NavigationRuntimeState): String? {
    val start = state.progress?.takeIf(plan::isRouteUsedUp)?.let(plan::startComingLast)
    return start?.id ?: activeLeg(plan, state)?.destinationPointId
}

internal fun navigationTargetName(plan: TourPlan, state: NavigationRuntimeState): String? =
    placeName(plan, navigationTargetId(plan, state))

/** The place's own name; the work it belongs to only stands in the list of stops. */
internal fun placeName(plan: TourPlan, id: String?): String? =
    id?.let { plan.selectedPoints.firstOrNull { point -> point.id == it }?.name }?.let { placeNameOf(it).name }

/** The place the user is at; null while the trip has not reached one. */
internal fun stayingAt(plan: TourPlan, state: NavigationRuntimeState): String? =
    placeName(plan, navigationTargetId(plan, state) ?: state.progress?.completedPointIds?.lastOrNull())

/** Card title: the next stop, or what is going on when there is no stop to head for. */
internal fun navigationHeadline(plan: TourPlan, state: NavigationRuntimeState): String {
    val progressState = state.progress?.state
    return when {
        progressState == NavigationState.COMPLETED -> NavigationCopy.FINISHED
        progressState == NavigationState.ENDED -> NavigationCopy.ENDED
        plan.legs.isEmpty() && !state.isRunning -> NavigationCopy.RECOVER_TITLE
        // A walk to a station ends at no chosen place; the one behind the rides is where the user wants to go.
        else -> navigationTargetName(plan, state) ?: headedForName(plan, state) ?: NavigationCopy.BACK_TO_START
    }
}

/** The app leads this trip, and the user is not at a place. */
internal fun isOnTheWay(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    plan.externalMap == null && state.progress?.state in ON_THE_WAY_STATES

/** How far what is under way still goes, and how long that takes. */
internal data class NavigationGlance(val distanceMeters: Double, val secondsLeft: Double?)

/**
 * How far the end of the leg under way is, and how long it still takes; a walk that is cut into
 * several legs counts as one. The distance is what the route has left without the legs after it.
 * The time is the leg's planned time, cut down by the share of the way that is already behind, and
 * longer than planned for somebody who is further away than the leg is long; a ride gets none, since
 * its timetable says when it arrives. Null when there is nothing to tell: a map app guides, the user
 * is not on the way, or no distance is known yet.
 */
internal fun navigationGlance(plan: TourPlan, state: NavigationRuntimeState): NavigationGlance? {
    val progress = state.progress ?: return null
    if (!isOnTheWay(plan, state)) return null
    val index = activeLegIndex(plan, state)
    val way = plan.legsToNextPlace(index).sameWalk()
    val leg = way.firstOrNull() ?: return null
    val distance = state.remainingDistanceMeters - plan.legs.drop(index + way.size).sumOf(TourLeg::distanceMeters)
    if (state.remainingDistanceMeters <= 0.0 || distance <= 0.0) return null
    val further = way.drop(1)
    // Without a position the whole leg is still to go.
    val whole = state.routePosition?.lengthMeters?.takeIf { it > 0.0 && progress.state != NavigationState.NEXT_STOP }
    val ofThisLeg = distance - further.sumOf(TourLeg::distanceMeters)
    val share = if (whole != null) (ofThisLeg / whole).coerceAtLeast(0.0) else 1.0
    val seconds = leg.durationSeconds * share + further.sumOf(TourLeg::durationSeconds)
    return NavigationGlance(distance, seconds.takeIf { !leg.isRide() && it > 0.0 })
}

/** From here on "到达" stands in the small card too: the place can be in sight before the app knows. */
private const val NEAR_STOP_METERS = 150.0

/**
 * Whether the small card of a road has "到达". Where only a rough position is allowed it stands there all
 * the way: nobody but the user can tell then, and the banner asks for that tap.
 */
internal fun hasArrivalAtHand(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    state.isRunning && state.progress?.state == NavigationState.NAVIGATING && (state.isExactLocationMissing || isNearStop(plan, state))

private fun isNearStop(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    !state.isLocationStale && navigationGlance(plan, state)?.let { it.distanceMeters <= NEAR_STOP_METERS } == true

/** Whole minutes left, never none: the last steps take a moment too. */
internal fun minutesLeft(seconds: Double): Int = ceil(seconds / SECONDS_PER_MINUTE).toInt().coerceAtLeast(1)

/** The time on the clock [secondsLeft] from [now], to the nearest minute, with its day where that is not today. */
internal fun arrivalClock(secondsLeft: Double, now: ZonedDateTime): String {
    val arrival = now.plusSeconds(secondsLeft.roundToLong() + SECONDS_PER_MINUTE / 2)
    return arrival.format(DateTimeFormatter.ofPattern("HH:mm")).withDay(arrival, now.toInstant())
}

/**
 * One quiet line under the title: state, leg and what the whole route still has. On the way to
 * the last place the large figure already says how far it is, so the line leaves it out while
 * that figure shows, and also where a ride has no length. The legs of a transit trip are not
 * counted: they are walks and rides, and their number says nothing about the places. Null when
 * there is nothing to say.
 */
internal fun navigationStatusLine(plan: TourPlan, state: NavigationRuntimeState): String? {
    if (state.isTripOver || plan.legs.isEmpty()) return null
    val distance = if (plan.externalMap == null) {
        val index = activeLegIndex(plan, state)
        val isLastPart = index + plan.legsToNextPlace(index).size > plan.legs.lastIndex
        val figureSaysIt = isLastPart && navigationGlance(plan, state) != null
        val isKnown = plan.mode != TravelMode.TRANSIT || plan.legs.drop(index.coerceAtLeast(0)).lengthIfKnown() != null
        state.remainingDistanceMeters
            .takeIf { it > 0.0 && isKnown && !figureSaysIt }
            ?.let { NavigationCopy.remainingRoute(CommonCopy.distance(it)) }
    } else {
        straightDistanceAhead(state)
    }
    val leg = NavigationCopy.leg(legNumber(plan, state), plan.legs.size).takeUnless { hasTransitJourney(plan) }
    return listOfNotNull(stateLabel(plan, state), leg, distance).joinToString(" · ").ifEmpty { null }
}

/**
 * How far the next place of a trip in a map app is. Only that app knows how long the way is, so it
 * is a straight line. Nobody looks for the position while the trip is paused, and what was measured
 * before is old then; at a place none is waited for.
 */
private fun straightDistanceAhead(state: NavigationRuntimeState): String? =
    if (!state.isRunning || state.progress?.state in LEG_BEHIND_STATES) {
        null
    } else {
        state.currentTargetDistanceMeters?.let(CommonCopy::straightDistance) ?: ExternalMapCopy.WAITING_LOCATION
    }

/**
 * What the card says while no usable position comes in; null when there is nothing to say. Once none
 * has come for a while, a transit leg that the timetable can end goes on by it, as long as that still
 * holds. Every other leg can only wait: a road is followed by position, and a chosen place is never
 * reached by the clock. A trip that has just gone on waits as well, and nothing is wrong with the reception.
 */
internal fun staleLocationNotice(plan: TourPlan, state: NavigationRuntimeState): String? {
    val progress = state.progress ?: return null
    if (!state.isRunning || progress.state !in ON_THE_WAY_STATES) return null
    val waiting = NavigationCopy.WAITING_FOR_LOCATION.takeIf { state.isLocationStale }
    return when (navigationKind(plan, state)) {
        NavigationKind.TRANSIT -> {
            val isByTimetable = plan.legEndsByTimetable(progress.legIndex) && !state.hasOldTimes && !state.isOnEarlierRide
            // Aboard, rough positions can still move the user on the map while the clock ends the ride.
            if (state.isLocationLost && isByTimetable) NavigationCopy.TIMETABLE_WITHOUT_LOCATION else waiting
        }
        NavigationKind.ROAD -> waiting
        // The map app's card already says when it waits for a position.
        NavigationKind.EXTERNAL, NavigationKind.RECOVER, NavigationKind.AT_STOP -> null
    }
}

/** Only states the user can not see from the map get a word; driving along needs none. */
private fun stateLabel(plan: TourPlan, state: NavigationRuntimeState): String? {
    val progress = state.progress ?: return null
    return when (progress.state) {
        // One that was stopped half way has set out long ago, and the list of trips says so as well.
        NavigationState.PLANNED -> NavigationCopy.STATE_PLANNED.takeIf { StoredTourV2.from(plan, progress).isUnstarted }
        NavigationState.ARRIVING -> NavigationCopy.STATE_ARRIVING.takeUnless {
            plan.externalMap != null && mayBeAwayAgain(progress, state.currentTargetDistanceMeters)
        }
        NavigationState.DWELLING -> NavigationCopy.STATE_DWELLING
        NavigationState.NEXT_STOP -> NavigationCopy.STATE_NEXT_STOP
        else -> null
    }
}

/** Finished or ended: there is no way left to lead. */
internal val NavigationRuntimeState.isTripOver: Boolean get() = progress?.isOver == true

/** The app leads the way now: the trip runs and is not over. */
internal fun isGuided(state: NavigationRuntimeState): Boolean = state.isRunning && !state.isTripOver

/** 1-based leg number; a tour that is dwelling before its first leg reads as leg 1. */
private fun legNumber(plan: TourPlan, state: NavigationRuntimeState): Int = (activeLegIndex(plan, state) + 1).coerceAtLeast(1)
