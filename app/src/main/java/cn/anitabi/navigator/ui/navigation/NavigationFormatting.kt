package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isExternalMapNavigation
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.discovery.PanelDetent

private val TERMINAL_STATES = setOf(NavigationState.COMPLETED, NavigationState.ENDED)

/** Which card and background the navigation screen shows. [key] picks the card's medium height. */
internal enum class NavigationKind(val key: String, val defaultDetent: PanelDetent) {
    /** Google draws the guidance; the card sits below the map, never over it. */
    ROAD("nav:road", PanelDetent.HALF),
    TRANSIT("nav:transit", PanelDetent.HALF),
    EXTERNAL("nav:external", PanelDetent.HALF),

    /** A saved tour waiting for its route: no map is created and the card opens fully. */
    RECOVER("nav:recover", PanelDetent.EXPANDED),
}

internal fun navigationKind(plan: TourPlan, state: NavigationRuntimeState): NavigationKind = when {
    plan.legs.isEmpty() && !state.isRunning -> NavigationKind.RECOVER
    plan.executionStrategy.isExternalMapNavigation() -> NavigationKind.EXTERNAL
    plan.mode == TravelMode.TRANSIT -> NavigationKind.TRANSIT
    else -> NavigationKind.ROAD
}

/** True when the in-app transit timeline belongs on the card. */
internal fun hasTransitJourney(plan: TourPlan): Boolean =
    plan.mode == TravelMode.TRANSIT && plan.legs.isNotEmpty() && !plan.executionStrategy.isExternalMapNavigation()

internal fun activeLeg(plan: TourPlan, state: NavigationRuntimeState): TourLeg? =
    plan.legs.getOrNull(state.progress?.legIndex ?: 0)

internal fun navigationTargetId(plan: TourPlan, state: NavigationRuntimeState): String? =
    activeLeg(plan, state)?.destinationPointId

internal fun navigationTargetName(plan: TourPlan, state: NavigationRuntimeState): String? =
    navigationTargetId(plan, state)?.let { id -> plan.selectedPoints.firstOrNull { it.id == id }?.name }

/** Card title: the next stop, or what is going on when there is no stop to head for. */
internal fun navigationHeadline(plan: TourPlan, state: NavigationRuntimeState): String {
    val progressState = state.progress?.state
    return when {
        progressState == NavigationState.COMPLETED -> NavigationCopy.FINISHED
        progressState == NavigationState.ENDED -> NavigationCopy.ENDED
        plan.legs.isEmpty() && !state.isRunning -> NavigationCopy.RECOVER_TITLE
        else -> navigationTargetName(plan, state) ?: if (plan.mode == TravelMode.TRANSIT) {
            NavigationCopy.leg(legNumber(state), plan.legs.size)
        } else {
            NavigationCopy.BACK_TO_START
        }
    }
}

/** One quiet line under the title: state, leg and distance. Null when there is nothing to say. */
internal fun navigationStatusLine(plan: TourPlan, state: NavigationRuntimeState): String? {
    val progressState = state.progress?.state
    if (progressState in TERMINAL_STATES || plan.legs.isEmpty()) return null
    val external = plan.executionStrategy.isExternalMapNavigation()
    val distance = when {
        external -> state.currentTargetDistanceMeters?.let(CommonCopy::straightDistance) ?: NavigationCopy.WAITING_LOCATION
        state.remainingDistanceMeters > 0.0 -> NavigationCopy.remaining(CommonCopy.distance(state.remainingDistanceMeters))
        else -> null
    }
    val parts = listOfNotNull(stateLabel(progressState), NavigationCopy.leg(legNumber(state), plan.legs.size), distance)
    return parts.joinToString(" · ")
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

internal fun navigationSource(plan: TourPlan): String = when {
    plan.executionStrategy == TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN -> NavigationCopy.SOURCE_JAPAN
    plan.executionStrategy == TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND -> NavigationCopy.SOURCE_AMAP
    plan.mode == TravelMode.TRANSIT -> NavigationCopy.SOURCE
    else -> NavigationCopy.SOURCE_NAVIGATION
}

/** Label for opening the current leg in the other app. */
internal fun openLegLabel(plan: TourPlan): String =
    if (plan.executionStrategy == TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND) NavigationCopy.OPEN_AMAP else NavigationCopy.OPEN_GOOGLE_MAPS

internal fun isTerminal(state: NavigationState?): Boolean = state in TERMINAL_STATES

internal fun externalTransitNeedsResume(isRunning: Boolean, isPaused: Boolean): Boolean =
    isPaused || !isRunning

/** 1-based leg number; a tour that is dwelling before its first leg reads as leg 1. */
private fun legNumber(state: NavigationRuntimeState): Int = ((state.progress?.legIndex ?: 0) + 1).coerceAtLeast(1)
