package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.reroutingWords
import cn.anitabi.navigator.ui.copy.NavigationCopy

/** How the words of a walk begin that only name where it leads. */
private val GOAL_ONLY_WORDS = listOf("步行至", "步行到", "步行前往")

/** True for the words of a walk that tell no way: what shows them has named the goal already. */
internal fun namesOnlyTheGoal(words: String): Boolean = GOAL_ONLY_WORDS.any(words::startsWith)

/**
 * What to do, in the words of the route, where nothing else on the screen says it. The banner
 * tells the turn, the ride or the goal of the walk; the card adds only what it leaves out, which
 * way to walk to a station. A problem has its own place on the card.
 */
internal fun cardInstruction(plan: TourPlan, state: NavigationRuntimeState): String? {
    val saidOnTheCard = setOf(navigationHeadline(plan, state), state.errorMessage)
    val words = state.instruction.takeUnless { it.isBlank() || it in saidOnTheCard } ?: return null
    val hasBanner = navigationBanner(plan, state) != null
    return when (navigationKind(plan, state)) {
        // The title says where the user is. Only that the trip gets ready to go on is news there.
        NavigationKind.AT_STOP -> words.takeIf { state.isPreparing }
        NavigationKind.EXTERNAL, NavigationKind.RECOVER -> words
        NavigationKind.ROAD -> words.takeUnless { hasBanner }
        NavigationKind.TRANSIT -> words.takeIf { !hasBanner || isWalkDirection(plan, state) }
    }
}

/**
 * What the [banner] tells to do, for a card that lies on it and has to say so itself. Null for the
 * ride under way: its timetable is on the card.
 */
internal fun bannerInWords(banner: NavigationBanner, plan: TourPlan, state: NavigationRuntimeState): String? =
    banner.sentence.takeUnless { cardRide(plan, state)?.isUnderWay == true }

private fun isWalkDirection(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    state.progress?.state == NavigationState.NAVIGATING && !namesOnlyTheGoal(state.instruction) &&
        activeLeg(plan, state)?.vehicle() == TransitVehicle.WALK

/**
 * What is said about the position. Where only a rough one is allowed, waiting never brings an exact
 * one, so from the first moment on this says what leads the trip on instead. That is the same as where
 * none comes in, see [staleLocationNotice].
 */
internal fun positionNotice(plan: TourPlan, state: NavigationRuntimeState): String? {
    if (!state.isExactLocationMissing) return staleLocationNotice(plan, state)
    return when (staleLocationNotice(plan, state.copy(isLocationStale = true))) {
        null -> null
        NavigationCopy.TIMETABLE_WITHOUT_LOCATION -> NavigationCopy.TIMETABLE_WITHOUT_PERMISSION
        else -> NavigationCopy.arriveWithoutPermission(arrivalButton(plan, state))
    }
}

/** The word on the button for arriving. The card of a road has another one in it until the place is near. */
private fun arrivalButton(plan: TourPlan, state: NavigationRuntimeState): String =
    if (navigationKind(plan, state) == NavigationKind.ROAD && !isNearStop(plan, state)) NavigationCopy.I_ARRIVED else NavigationCopy.ARRIVED

/** What is going on with the route and the position, as far as the banner does not say it. */
internal fun cardNotices(plan: TourPlan, state: NavigationRuntimeState): List<String> {
    // Before the first route there is none to plan again: the state's own words say what it waits for.
    val planning = reroutingWords(plan, state.progress).takeIf { state.isRerouting && plan.legs.isNotEmpty() }
    val banner = navigationBanner(plan, state)
    return listOfNotNull(planning, positionNotice(plan, state)).filterNot { it == banner?.text || it == banner?.note?.text }
}
