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
 * Planned, and no place reached but the one it begins at: the start counts as reached as soon as
 * guidance begins, wherever the user was then.
 */
val StoredTourV2.isUnstarted: Boolean
    get() = navigationState == NavigationState.PLANNED && completedPointIds.all { it == startPointId }
