package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.NavigationRuntimeState

/** Where the card stands, which decides how much of it can be counted on to be seen. */
internal enum class CardPlace {
    /** Below the map. It can be closed down to its header, and on the road it stays so. */
    BELOW_MAP,

    /** Beside the map, as tall as the window and never closed. */
    BESIDE_MAP,
}

internal fun cardPlace(isBesideMap: Boolean): CardPlace = if (isBesideMap) CardPlace.BESIDE_MAP else CardPlace.BELOW_MAP

/** True on the road, where the card stays closed: what has to be seen all the same stands in its header. */
internal fun showsHeaderOnly(plan: TourPlan, state: NavigationRuntimeState, place: CardPlace): Boolean =
    place == CardPlace.BELOW_MAP && isGuided(state) && navigationKind(plan, state) == NavigationKind.ROAD
