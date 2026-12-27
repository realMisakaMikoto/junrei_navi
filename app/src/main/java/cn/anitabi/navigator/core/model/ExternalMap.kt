package cn.anitabi.navigator.core.model

import kotlinx.serialization.Serializable

/** Map apps that can guide a trip leg by leg when no route could be planned in this app. */
@Serializable
enum class ExternalMapApp {
    GOOGLE_MAPS,
    AMAP,
}

/** The map app that knows the same places as this provider. */
val MapProvider.externalMapApp: ExternalMapApp
    get() = when (this) {
        MapProvider.AMAP, MapProvider.BAIDU -> ExternalMapApp.AMAP
        MapProvider.GOOGLE, MapProvider.TRANSITOUS -> ExternalMapApp.GOOGLE_MAPS
    }

/**
 * This trip for a map app. Nothing is asked of a route service, so the legs only say where each
 * one ends; the map app plans them itself when they are opened.
 */
fun TourPlan.forExternalMap(app: ExternalMapApp = mapProvider.externalMapApp): TourPlan {
    val start = initialStart ?: orderedPoints.first().coordinate
    return copy(
        // The chosen start is a stop like any other: the user is rarely standing there yet.
        legs = externalMapLegs(start, orderedPoints, returnTo = start),
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
        departureTime = null,
        arrivalTime = null,
        externalMap = app,
    )
}

/** One leg to each of [stops] and, for a round trip, one more to [returnTo]. */
fun TourPlan.externalMapLegs(start: GeoPoint, stops: List<PilgrimagePoint>, returnTo: GeoPoint): List<TourLeg> {
    val targets = stops.map { it.coordinate to it.id } +
        if (endPolicy == EndPolicy.RETURN_TO_START) listOf(returnTo to null) else emptyList()
    val origins = listOf(start) + targets.map { it.first }
    return targets.zip(origins) { (to, pointId), from ->
        TourLeg(
            from = from,
            to = to,
            mode = mode,
            geometry = emptyList(),
            steps = emptyList(),
            distanceMeters = 0.0,
            durationSeconds = 0.0,
            source = EXTERNAL_MAP_LEG_SOURCE,
            provider = mapProvider,
            destinationPointId = pointId,
        )
    }
}

/** A trip already under way, in the order it was really visited: what is done comes first. */
fun TourPlan.withVisitedStopsFirst(progress: NavigationProgress): TourPlan {
    val places = selectedPoints.associateBy(PilgrimagePoint::id)
    val visited = progress.completedPointIds.mapNotNull(places::get)
    // A route planned again on the way leaves out what was visited before; it belongs to the trip all the same.
    return copy(orderedPoints = (visited + orderedPoints + selectedPoints).distinctBy(PilgrimagePoint::id))
}

/** [progress] on this plan's own legs, continuing after the last stop already visited. */
fun TourPlan.continueAfterVisitedStops(progress: NavigationProgress): NavigationProgress {
    val lastVisitedLeg = legs.indexOfLast { it.destinationPointId in progress.completedPointIds }
    return progress.copy(
        legIndex = (lastVisitedLeg + 1).coerceAtMost(legs.lastIndex).coerceAtLeast(0),
        stepIndex = 0,
    )
}

private const val EXTERNAL_MAP_LEG_SOURCE = "external-map"
