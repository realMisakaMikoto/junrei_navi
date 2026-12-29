package cn.anitabi.navigator.core.model

/** A transit trip, or what is left of one, whose stops are so close that no ride is in it. */
val TourPlan.isWalkedTransit: Boolean
    get() = mode == TravelMode.TRANSIT && externalMap == null && legs.isNotEmpty() && legs.all { it.mode == TravelMode.WALK }

/** How this trip really travels: a trip without a ride is never called transit. */
val TourPlan.shownMode: TravelMode
    get() = if (isWalkedTransit) TravelMode.WALK else mode

/** A visit with no movement, including two distinct pins at the same routing coordinate. */
internal val TourLeg.isStationary: Boolean
    get() = from == to || (distanceMeters == 0.0 && durationSeconds == 0.0 && geometry.size <= 1 && steps.isEmpty())

/** The services that actually contributed a route. An unresolved trip only knows its regional provider. */
internal fun List<TourLeg>.routeProviders(fallback: MapProvider): List<MapProvider> {
    if (isEmpty()) return listOf(fallback)
    val providers = filterNot { it.isStationary }.mapTo(mutableSetOf()) { it.provider }
    return providers.sortedByDescending { it == fallback }
}

/** Who planned the route shown. Transitous only plans rides, so its walks name another service. */
val TourPlan.routeProvider: MapProvider
    get() = if (isWalkedTransit) legs.firstOrNull { !it.isStationary }?.provider ?: mapProvider else mapProvider
