package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy

/** How the words of a walk begin that only name where it leads. The banner names that itself. */
private val GOAL_ONLY_WORDS = listOf("步行至", "步行到", "步行前往")

/**
 * What to do, in the words of the route, where nothing else on the screen says it. While the app
 * guides, the banner tells the turn, the ride or the goal of the walk, and the card adds only what
 * it leaves out: which way to walk to a station.
 */
internal fun cardInstruction(plan: TourPlan, state: NavigationRuntimeState): String? {
    val words = state.instruction.takeIf { it.isNotBlank() && it != navigationHeadline(plan, state) } ?: return null
    val isGuided = state.isRunning && !isTerminal(state.progress?.state)
    return when (navigationKind(plan, state)) {
        NavigationKind.AT_STOP -> null
        NavigationKind.EXTERNAL, NavigationKind.RECOVER -> words
        NavigationKind.ROAD -> words.takeUnless { isGuided }
        NavigationKind.TRANSIT -> words.takeIf { !isGuided || isWalkDirection(plan, state) }
    }
}

private fun isWalkDirection(plan: TourPlan, state: NavigationRuntimeState): Boolean {
    val leg = activeLeg(plan, state) ?: return false
    return state.progress?.state == NavigationState.NAVIGATING && leg.vehicle() == TransitVehicle.WALK &&
        GOAL_ONLY_WORDS.none(state.instruction::startsWith)
}

/** What is going on with the route and the position, as far as the banner does not say it. */
internal fun cardNotices(plan: TourPlan, state: NavigationRuntimeState): List<String> {
    val planning = when {
        // Before the first route there is none to plan again: the state's own words say what it waits for.
        !state.isRerouting || plan.legs.isEmpty() -> null
        plan.mode == TravelMode.TRANSIT -> NavigationCopy.REPLANNING
        else -> NavigationCopy.REROUTING
    }
    val banner = navigationBanner(plan, state)
    return listOfNotNull(planning, staleLocationNotice(plan, state)).filterNot { it == banner?.text || it == banner?.note?.text }
}
