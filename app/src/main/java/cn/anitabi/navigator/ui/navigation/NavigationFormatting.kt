package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.core.model.routeProvider
import cn.anitabi.navigator.core.navigation.legEndsByTimetable
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.roundToLong

private val TERMINAL_STATES = setOf(NavigationState.COMPLETED, NavigationState.ENDED)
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
    state.isRunning && state.progress?.state == NavigationState.DWELLING -> NavigationKind.AT_STOP
    plan.mode == TravelMode.TRANSIT -> NavigationKind.TRANSIT
    else -> NavigationKind.ROAD
}

/** A road trip that is not under way has news instead of turns, and the small card has no room for them. */
internal fun defaultDetent(kind: NavigationKind, isRunning: Boolean): PanelDetent =
    if (kind == NavigationKind.ROAD && !isRunning) PanelDetent.HALF else kind.defaultDetent

/** True when the in-app transit timeline belongs on the card. */
internal fun hasTransitJourney(plan: TourPlan): Boolean =
    plan.mode == TravelMode.TRANSIT && plan.legs.isNotEmpty() && plan.externalMap == null

/** The leg the screen is about. One who leaves a place is already on the way to the next. */
internal fun activeLegIndex(plan: TourPlan, state: NavigationRuntimeState): Int {
    val index = state.progress?.legIndex ?: 0
    val isLeaving = plan.externalMap == null && state.progress?.state == NavigationState.NEXT_STOP
    return if (isLeaving && index < plan.legs.lastIndex) index + 1 else index
}

internal fun activeLeg(plan: TourPlan, state: NavigationRuntimeState): TourLeg? = plan.legs.getOrNull(activeLegIndex(plan, state))

internal fun navigationTargetId(plan: TourPlan, state: NavigationRuntimeState): String? =
    activeLeg(plan, state)?.destinationPointId

internal fun navigationTargetName(plan: TourPlan, state: NavigationRuntimeState): String? =
    placeName(plan, navigationTargetId(plan, state))

/** The place's own name; the work it belongs to only stands in the list of stops. */
internal fun placeName(plan: TourPlan, id: String?): String? =
    id?.let { plan.selectedPoints.firstOrNull { point -> point.id == it }?.name }?.let { placeNameOf(it).name }

/** What comes after the place the user is at. */
internal data class NextStop(
    /** Null when the trip leads back to where it began. */
    val name: String?,
    val mode: TravelMode,
    /** Known for a road only: a ride is planned again by the timetable of the moment the user leaves. */
    val meters: Double?,
    val seconds: Double?,
)

internal fun nextStop(plan: TourPlan, state: NavigationRuntimeState): NextStop? {
    val ahead = plan.legs.drop((state.progress?.legIndex ?: 0) + 1).ifEmpty { return null }
    val stop = ahead.indexOfFirst { it.destinationPointId != null }
    val legs = if (stop < 0) ahead else ahead.take(stop + 1)
    val isRoad = plan.mode != TravelMode.TRANSIT
    return NextStop(
        name = placeName(plan, legs.last().destinationPointId),
        mode = plan.mode,
        meters = legs.sumOf(TourLeg::distanceMeters).takeIf { isRoad && it > 0.0 },
        seconds = legs.sumOf(TourLeg::durationSeconds).takeIf { isRoad && it > 0.0 },
    )
}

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
        else -> navigationTargetName(plan, state) ?: if (hasTransitJourney(plan)) {
            NavigationCopy.leg(legNumber(plan, state), plan.legs.size)
        } else {
            NavigationCopy.BACK_TO_START
        }
    }
}

/** The large figures of the card: how far the leg under way still goes, and how long that takes. */
internal data class NavigationGlance(val distanceMeters: Double, val secondsLeft: Double?)

/**
 * How far the end of the leg under way is, and how long it still takes. The distance is what the
 * route has left without the legs after this one. The time is the leg's planned time, cut down
 * by the share of the way that is already behind; a ride gets none, since its timetable says
 * when it arrives. Null when there is nothing to tell: a map app guides, the
 * user is not on the way, or no distance is known yet.
 */
internal fun navigationGlance(plan: TourPlan, state: NavigationRuntimeState): NavigationGlance? {
    val progress = state.progress ?: return null
    if (plan.externalMap != null || progress.state !in ON_THE_WAY_STATES) return null
    val leg = activeLeg(plan, state) ?: return null
    val later = plan.legs.drop(activeLegIndex(plan, state) + 1).sumOf(TourLeg::distanceMeters)
    val distance = state.remainingDistanceMeters - later
    if (state.remainingDistanceMeters <= 0.0 || distance <= 0.0) return null
    // Without a position the whole leg is still to go.
    val whole = state.routePosition?.lengthMeters?.takeIf { it > 0.0 && progress.state != NavigationState.NEXT_STOP }
    val share = if (whole != null) (distance / whole).coerceIn(0.0, 1.0) else 1.0
    val seconds = (leg.durationSeconds * share).takeIf { leg.transit == null && leg.durationSeconds > 0.0 }
    return NavigationGlance(distance, seconds)
}

/** From here on "到达" stands in the small card too: the place can be in sight before the app knows. */
private const val NEAR_STOP_METERS = 150.0

internal fun isNearStop(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    state.isRunning && state.progress?.state == NavigationState.NAVIGATING && !state.isLocationStale &&
        navigationGlance(plan, state)?.let { it.distanceMeters <= NEAR_STOP_METERS } == true

/** Whole minutes left, never none: the last steps take a moment too. */
internal fun minutesLeft(seconds: Double): Int = ceil(seconds / SECONDS_PER_MINUTE).toInt().coerceAtLeast(1)

/** The time on the clock [secondsLeft] from [now], to the nearest minute. */
internal fun arrivalClock(secondsLeft: Double, now: LocalTime): String =
    now.plusSeconds(secondsLeft.roundToLong() + SECONDS_PER_MINUTE / 2)
        .truncatedTo(ChronoUnit.MINUTES)
        .format(DateTimeFormatter.ofPattern("HH:mm"))

/**
 * One quiet line under the title: state, leg and what the whole route still has. On the last leg
 * the large figure already says how far it is, so the line leaves it out while that figure shows.
 * Where the title names the leg, because no chosen place ends it, the line does not say it again.
 * Null when there is nothing to say.
 */
internal fun navigationStatusLine(plan: TourPlan, state: NavigationRuntimeState): String? {
    val progressState = state.progress?.state
    if (progressState in TERMINAL_STATES || plan.legs.isEmpty()) return null
    val distance = if (plan.externalMap == null) {
        val onLastLeg = activeLegIndex(plan, state) >= plan.legs.lastIndex
        val figureSaysIt = onLastLeg && navigationGlance(plan, state) != null
        state.remainingDistanceMeters
            .takeIf { it > 0.0 && !figureSaysIt }
            ?.let { NavigationCopy.remainingRoute(CommonCopy.distance(it)) }
    } else {
        // Only the map app knows how long the way is.
        state.currentTargetDistanceMeters?.let(CommonCopy::straightDistance) ?: ExternalMapCopy.WAITING_LOCATION
    }
    val leg = NavigationCopy.leg(legNumber(plan, state), plan.legs.size).takeUnless { it == navigationHeadline(plan, state) }
    return listOfNotNull(stateLabel(progressState), leg, distance).joinToString(" · ").ifEmpty { null }
}

/**
 * What the card says while no usable position comes in; null when there is nothing to say. A
 * transit leg that the timetable can end goes on by it. Every other leg can only wait: a road is
 * followed by position, and a chosen place is never reached by the clock.
 */
internal fun staleLocationNotice(plan: TourPlan, state: NavigationRuntimeState): String? {
    val progress = state.progress ?: return null
    if (!state.isLocationStale || !state.isRunning || progress.state !in ON_THE_WAY_STATES) return null
    return when (navigationKind(plan, state)) {
        NavigationKind.TRANSIT -> if (plan.legEndsByTimetable(progress.legIndex)) {
            NavigationCopy.TIMETABLE_WITHOUT_LOCATION
        } else {
            NavigationCopy.WAITING_FOR_LOCATION
        }
        NavigationKind.ROAD -> NavigationCopy.WAITING_FOR_LOCATION
        // The map app's card already says when it waits for a position.
        NavigationKind.EXTERNAL, NavigationKind.RECOVER, NavigationKind.AT_STOP -> null
    }
}

/** Only states the user can not see from the map get a word; driving along needs none. */
internal fun stateLabel(state: NavigationState?): String? = when (state) {
    NavigationState.PLANNED -> NavigationCopy.STATE_PLANNED
    NavigationState.ARRIVING -> NavigationCopy.STATE_ARRIVING
    NavigationState.DWELLING -> NavigationCopy.STATE_DWELLING
    NavigationState.NEXT_STOP -> NavigationCopy.STATE_NEXT_STOP
    else -> null
}

/** Stops after the current target can be changed while a tour is under way and has stops left. */
internal fun canEditFutureStops(plan: TourPlan, state: NavigationRuntimeState): Boolean {
    val progress = state.progress ?: return false
    if (progress.state == NavigationState.PLANNED || progress.state in TERMINAL_STATES) return false
    return plan.legs.indices
        .drop(progress.legIndex.coerceAtLeast(0))
        .any { plan.legs[it].destinationPointId != null }
}

/** Who planned the route; Transitous also asks for its open-data credit. */
internal fun navigationSource(plan: TourPlan): String = plan.externalMap?.let(ExternalMapCopy::plannedBy) ?: when (plan.routeProvider) {
    MapProvider.GOOGLE -> NavigationCopy.SOURCE_GOOGLE
    MapProvider.AMAP -> NavigationCopy.SOURCE_AMAP
    MapProvider.TRANSITOUS -> NavigationCopy.SOURCE_TRANSITOUS
}

internal fun isTerminal(state: NavigationState?): Boolean = state in TERMINAL_STATES

/** 1-based leg number; a tour that is dwelling before its first leg reads as leg 1. */
private fun legNumber(plan: TourPlan, state: NavigationRuntimeState): Int = (activeLegIndex(plan, state) + 1).coerceAtLeast(1)
