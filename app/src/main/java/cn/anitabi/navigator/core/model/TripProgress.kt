package cn.anitabi.navigator.core.model

/**
 * Places of the trip already reached: the one count every screen shows. An id that is none of the
 * trip's places, as after the later stops were changed, does not count.
 */
fun TourPlan.reachedCount(progress: NavigationProgress?): Int {
    val reached = progress?.completedPointIds.orEmpty()
    return selectedPoints.count { it.id in reached }
}

/** As [TourPlan.reachedCount], for a trip as it is stored. */
fun StoredTourV2.reachedCount(): Int = selectedPoints.count { it.id in completedPointIds }

/**
 * Every place of the trip in the order it is visited in. A route planned again on the way holds only
 * the places that were left, so the ones [reached] before it come first, as they were reached.
 */
fun TourPlan.placesInOrder(reached: Set<String>): List<PilgrimagePoint> {
    val onRoute = orderedPoints.mapTo(HashSet(), PilgrimagePoint::id)
    val places = selectedPoints.associateBy(PilgrimagePoint::id)
    return reached.filterNot(onRoute::contains).mapNotNull(places::get) + orderedPoints
}

/** The place the trip begins at. Null when it began where the user was, or a route planned on the way has left it behind. */
val TourPlan.startPlace: PilgrimagePoint?
    get() = orderedPoints.firstOrNull()?.takeIf { first ->
        // Choosing the first frame as an independent pin keeps a real arrival at that frame.
        val leg = legs.firstOrNull()
        first.coordinate == initialStart && !(leg?.destinationPointId == first.id && leg.from == leg.to)
    }

/**
 * The start, where it counts as reached as soon as guidance begins and so tells of no way made.
 * Null where the way led there as to any other place: in a map app, and when the user set out
 * somewhere else. There it was really reached.
 */
val StoredTourV2.tickedOffStartId: String?
    get() = startPointId?.takeUnless { externalMap != null || isStartAStop }

/** Planned, and no place reached on the way. */
val StoredTourV2.isUnstarted: Boolean
    get() = navigationState == NavigationState.PLANNED && completedPointIds.all { it == tickedOffStartId }
