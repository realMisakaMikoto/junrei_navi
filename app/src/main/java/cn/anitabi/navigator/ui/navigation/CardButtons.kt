package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Composable
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.home.layers.hasSettledOn

/**
 * The [actions] of the card, as soon as its buttons have stood where they are for a moment. The trip
 * changes them by itself, at the very time when the user reaches for "到达": the app notices the
 * arrival, and under the finger lies "结束", which ends the trip without a question.
 */
@Composable
internal fun actionsMeantNow(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions): NavigationActions =
    if (hasSettledOn(buttonsOf(plan, state))) actions else actions.withoutSteps()

/** All that decides which buttons the card has. A trip in a map app has other ones for every step. */
private fun buttonsOf(plan: TourPlan, state: NavigationRuntimeState): Any = listOf(
    navigationKind(plan, state),
    state.isRunning,
    state.isTripOver,
    isNearStop(plan, state),
    state.progress?.state.takeIf { plan.externalMap != null },
)
