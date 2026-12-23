package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.laterStops

/**
 * True while something can be changed after the place the user heads for: there is a later stop, or
 * one of the [offered] places can become one. A trip that waits for its route has to get that first.
 */
internal fun canEditLaterStops(state: NavigationRuntimeState, offered: List<PilgrimagePoint>): Boolean {
    if (state.plan?.legs.isNullOrEmpty()) return false
    val later = laterStops(state, offered) ?: return false
    return later.addablePoints.isNotEmpty() || later.futurePoints.any { it.id != later.fixedEndPointId }
}
