package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.MapToolMinimum

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.requiresBaiduTiles
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.map.FollowFraming
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.MapGuidance
import cn.anitabi.navigator.ui.map.followFraming
import java.time.Instant

/** On the way the map stays with the user; at a place it shows the way to the next one, and otherwise the whole route. */
internal fun initialView(kind: NavigationKind, isRunning: Boolean): GuidanceView =
    if (isRunning && kind != NavigationKind.AT_STOP) GuidanceView.FOLLOW else GuidanceView.OVERVIEW

/**
 * The user and the way ahead of them, for the map. The way is shown the same while the trip gets ready
 * as once it is under way, so that the map does not move when it begins.
 */
internal fun mapGuidance(
    plan: TourPlan,
    state: NavigationRuntimeState,
    kind: NavigationKind,
    view: GuidanceView,
    isHeadingUp: Boolean,
    overviewRequest: Int = 0,
    now: Instant = Instant.now(),
    controlInsets: DpSize = DpSize(MapToolMinimum.width, 0.dp),
): MapGuidance {
    val progressState = state.progress?.state
    val isAtStop = kind == NavigationKind.AT_STOP
    val legIndex = when {
        progressState == NavigationState.COMPLETED -> plan.legs.size
        isAtStop -> (state.progress?.legIndex ?: 0) + 1
        else -> activeLegIndex(plan, state)
    }
    val isUnderWay = state.isRunning && !isAtStop && progressState != NavigationState.NEXT_STOP
    return MapGuidance(
        location = state.currentLocation,
        framing = framing(plan, isHeadingUp && !plan.streetNorthUp(legIndex), isOnFoot(plan, state, now)),
        legIndex = legIndex,
        position = state.routePosition.takeIf { isUnderWay },
        isApproximate = state.isLocationApproximate,
        // A position that could not be renewed says nothing about how exact it still is.
        accuracyMeters = state.currentLocationAccuracyMeters.takeUnless { state.isLocationStale },
        // Inside a vehicle the phone still tells where the user faces better than a line on the map.
        isOnFoot = plan.mode == TravelMode.WALK || plan.mode == TravelMode.TRANSIT || plan.externalMap != null,
        view = view,
        overviewLegs = overviewLegs(plan, kind, legIndex, state.isInHand),
        overviewMargins = overviewMargins(
            canComeBack = initialView(kind, state.isInHand) == GuidanceView.FOLLOW && state.currentLocation != null,
            controls = controlInsets,
        ),
        overviewRequest = overviewRequest,
        navigating = state.isInHand && progressState != NavigationState.COMPLETED,
    )
}

/**
 * A map app guides by its own map; this one only shows where the stops are, so north stays up. So it does
 * in a vehicle, while the walks of a transit trip are followed as every other walk.
 */
private fun framing(plan: TourPlan, isHeadingUp: Boolean, isOnFoot: Boolean): FollowFraming = when {
    plan.externalMap != null -> followFraming(TravelMode.TRANSIT, isHeadingUp)
    plan.mode == TravelMode.TRANSIT && isOnFoot -> followFraming(TravelMode.WALK, isHeadingUp)
    else -> followFraming(plan.mode, isHeadingUp)
}

/** Only the flat north-up street camera is calibrated. Keep drawing the user's heading and leave
 * the saved orientation untouched for the next leg. This never selects a routing provider or map. */
internal fun TourPlan.streetNorthUp(
    leg: Int,
    installed: Boolean = cn.anitabi.navigator.BuildConfig.APP_STREETS,
) = installed && legs.getOrNull(leg)?.requiresBaiduTiles == true

/** Whether the map can go round with the user, and the button for it is there. */
internal fun canTurnMap(plan: TourPlan, state: NavigationRuntimeState, kind: NavigationKind, now: Instant): Boolean =
    state.isRunning && (kind == NavigationKind.ROAD || kind == NavigationKind.TRANSIT && isOnFoot(plan, state, now)) &&
        !plan.streetNorthUp(activeLegIndex(plan, state))

private fun overviewLegs(plan: TourPlan, kind: NavigationKind, legIndex: Int, isInHand: Boolean): IntRange = when {
    !isInHand || legIndex !in plan.legs.indices -> IntRange.EMPTY
    kind == NavigationKind.AT_STOP -> legIndex..(legIndex..plan.legs.lastIndex)
        .firstOrNull { plan.legs[it].destinationPointId != null }.let { it ?: plan.legs.lastIndex }
    kind == NavigationKind.EXTERNAL -> IntRange.EMPTY
    else -> legIndex..plan.legs.lastIndex
}
