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

/**
 * Planned, and no place reached but the one it begins at: with guidance in this app the start counts
 * as reached as soon as that begins, wherever the user was then. A map app leads to the start as to
 * any other place, so there it was really reached.
 */
val StoredTourV2.isUnstarted: Boolean
    get() = navigationState == NavigationState.PLANNED && completedPointIds.all { it == startPointId && externalMap == null }
