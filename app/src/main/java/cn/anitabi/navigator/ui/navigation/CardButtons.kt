package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Composable
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.LEG_BEHIND_STATES
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.design.hasSettledOn

/**
 * The [actions] of the card, as soon as its buttons have stood where they are for a moment. The trip
 * changes them by itself, at the very time when the user reaches for "到达": the app notices the
 * arrival, and under the finger lies "结束", which ends the trip without a question. "结束" also comes
 * up where "开始导航" was, on the page that opens with that tap.
 */
@Composable
internal fun actionsMeantNow(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions): NavigationActions =
    if (hasSettledOn(buttonsOf(plan, state), comesWithPage = true)) actions else actions.withoutSteps()

/**
 * All that decides which buttons the card has. A button that stays where it is and only gets another
 * word is still the one that was meant.
 */
private fun buttonsOf(plan: TourPlan, state: NavigationRuntimeState): Any {
    val kind = navigationKind(plan, state)
    return listOf(
        kind,
        state.isRunning,
        state.isTripOver,
        // Near the place "到达" comes into the small card of a road. The other cards have it all the way.
        kind == NavigationKind.ROAD && hasArrivalAtHand(plan, state),
        // A trip in a map app has one button for its next step at a place, and two on the way there.
        kind == NavigationKind.EXTERNAL && state.progress?.state in LEG_BEHIND_STATES,
    )
}
