package cn.anitabi.navigator.ui.planner

import androidx.compose.runtime.Composable
import cn.anitabi.navigator.ui.design.hasSettledOn

/** What the button at the foot of the planner's card stands for. */
private enum class FooterStep { GENERATE, CANCEL, APPLY_ORDER, START }

/**
 * The [actions] of the planner, as soon as the button at the foot of its card has stood there for a
 * moment. One place holds them all: "取消" comes up where "生成路线" was, and "开始导航" where "取消"
 * was as soon as the route is there, so the second of two taps would take back the first.
 */
@Composable
internal fun actionsMeantNow(state: PlannerUiState, actions: PlannerActions): PlannerActions =
    if (hasSettledOn(footerStep(state), comesWithPage = true)) actions else actions.withoutSteps()

private fun footerStep(state: PlannerUiState): FooterStep = when {
    state.isLoading -> FooterStep.CANCEL
    state.plan == null -> FooterStep.GENERATE
    state.orderChanged -> FooterStep.APPLY_ORDER
    else -> FooterStep.START
}
