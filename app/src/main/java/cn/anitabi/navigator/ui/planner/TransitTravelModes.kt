package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TransitTravelMode

internal val allTransitTravelModes = listOf(
    TransitTravelMode.BUS,
    TransitTravelMode.SUBWAY,
    TransitTravelMode.TRAIN,
    TransitTravelMode.LIGHT_RAIL,
)

/** Nothing stored means no preference, so every kind is chosen. */
internal fun selectedTransitTravelModes(storedModes: Set<TransitTravelMode>): Set<TransitTravelMode> =
    if (storedModes.isEmpty()) allTransitTravelModes.toSet() else storedModes

internal fun toggledTransitTravelModes(
    storedModes: Set<TransitTravelMode>,
    toggledMode: TransitTravelMode,
): Set<TransitTravelMode> {
    val selected = selectedTransitTravelModes(storedModes)
    if (selected == setOf(toggledMode)) return storedModes
    val changed = if (toggledMode in selected) selected - toggledMode else selected + toggledMode
    return if (changed.containsAll(allTransitTravelModes)) emptySet() else changed
}
