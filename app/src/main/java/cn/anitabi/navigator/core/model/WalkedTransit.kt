package cn.anitabi.navigator.core.model

/** A transit trip, or what is left of one, whose stops are so close that no ride is in it. */
val TourPlan.isWalkedTransit: Boolean
    get() = mode == TravelMode.TRANSIT && externalMap == null && legs.isNotEmpty() && legs.all { it.mode == TravelMode.WALK }

/** How this trip really travels: a trip without a ride is never called transit. */
val TourPlan.shownMode: TravelMode
    get() = if (isWalkedTransit) TravelMode.WALK else mode

/** Who planned the route shown. Transitous only plans rides, so its walks name another service. */
val TourPlan.routeProvider: MapProvider
    get() = if (isWalkedTransit) legs.firstOrNull { it.from != it.to }?.provider ?: mapProvider else mapProvider
