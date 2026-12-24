package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.model.tickedOffStartId
import cn.anitabi.navigator.core.model.withVisitedStopsFirst
import cn.anitabi.navigator.core.navigation.afterRouteRefresh
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.navigation.showPlannedAnew
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import java.time.OffsetDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A saved trip with its new [plan]; [notices] say what could not be taken over as it was. */
internal data class ReplannedTrip(val saved: SavedTour, val plan: TourPlan, val notices: List<String>)

/**
 * Plans a saved trip again: the same places, order and settings. A trip that began where the user
 * was begins where they are now, and one that was stopped on the way goes on from there through
 * the places that are left.
 */
internal class SavedTripReplanner(
    private val planner: TourPlanner,
    private val repository: TourRepository,
    private val locationProvider: CurrentLocationProvider,
    private val clock: PlanningClock,
) {
    /** [looks] are the places of the trip with the names and pictures known once the route has come. */
    suspend fun replan(saved: SavedTour, looks: () -> List<PilgrimagePoint>): ReplannedTrip {
        val progress = saved.currentProgress()
        val timed = withTimeAhead(saved.withoutRoute(), isRideGone = saved.plan.missedRide(clock.instant()) != null)
        val routed = when {
            progress.isOver -> Planned(planner.rebuild(timed.plan, timed.plan.orderedPoints))
            progress.placesReached(saved.storedTour).isEmpty() -> wholeTrip(timed.plan, saved.storedTour)
            else -> restOfTrip(timed.plan, progress)
        }
        // The answer may arrive after the user has moved on; nothing of it is kept then.
        currentCoroutineContext().ensureActive()
        val plan = routed.plan.withLooksOf(looks())
        if (!keep(saved, plan, progress)) throw ConcurrentTourUpdateException()
        return ReplannedTrip(
            saved = requireNotNull(repository.get(saved.storedTour.id)),
            plan = plan,
            notices = listOfNotNull(timed.notice, routed.notice),
        )
    }

    /**
     * Writes only when what is stored changed: the trip itself, or the leg it stands at, which was
     * counted on the old route. A route by itself stays in memory.
     */
    private suspend fun keep(saved: SavedTour, plan: TourPlan, progress: NavigationProgress): Boolean {
        val next = if (progress.isOver) progress else progress.onNewRoute(plan)
        val before = saved.storedTour.toUnresolvedPlan(saved.plan.mapProvider, saved.plan.regionDataVersion)
        val isStoredAlready = next == progress && StoredTourV2.from(before, null) == StoredTourV2.from(plan, null)
        val isKept = storing {
            if (isStoredAlready) repository.publishRefreshedRouteIfCurrent(expected = saved, refreshedPlan = plan)
            else repository.saveReplannedIfCurrent(expected = saved, replanned = plan, progress = next)
        }
        if (isKept) showPlannedAnew(plan, next)
        return isKept
    }

    private suspend fun wholeTrip(trip: TourPlan, stored: StoredTourV2): Planned {
        // A trip from one of its places always begins there. Where that is the only one there is no way from it, but one to it.
        if (stored.startPointId != null) {
            if (trip.orderedPoints.size > 1) return Planned(planner.rebuild(trip, trip.orderedPoints))
            return Planned(planner.rebuild(trip.copy(initialStart = locationProvider.currentLocation()), trip.orderedPoints))
        }
        val here = positionFor(trip, trip.orderedPoints.map(PilgrimagePoint::coordinate), otherwise = stored.start)
        return Planned(
            plan = planner.rebuild(trip.copy(initialStart = here ?: stored.start), trip.orderedPoints),
            notice = SavedTripCopy.OLD_START.takeIf { here == null },
        )
    }

    private suspend fun restOfTrip(trip: TourPlan, progress: NavigationProgress): Planned {
        val places = trip.selectedPoints.associateBy(PilgrimagePoint::id)
        val lastPlace = progress.completedPointIds.mapNotNull(places::get).last().coordinate
        val ahead = trip.orderedPoints.filterNot { it.id in progress.completedPointIds }.map(PilgrimagePoint::coordinate) +
            listOfNotNull(trip.initialStart.takeIf { trip.endPolicy == EndPolicy.RETURN_TO_START })
        val here = if (ahead.isEmpty()) lastPlace else positionFor(trip, ahead, otherwise = lastPlace)
        return Planned(
            plan = planner.replanRemaining(
                plan = trip,
                currentLocation = here ?: lastPlace,
                completedPointIds = progress.completedPointIds,
                currentTime = clock.nowAt(trip.selectedPoints),
                keepOrder = true,
            ),
            notice = SavedTripCopy.LAST_PLACE_START.takeIf { here == null },
        )
    }

    /**
     * A departure or arrival that has passed can only be kept by leaving now. So can an arrival
     * whose ride [isRideGone]: the same question would find that ride again.
     */
    private fun withTimeAhead(trip: TourPlan, isRideGone: Boolean): Planned {
        if (trip.mode != TravelMode.TRANSIT) return Planned(trip)
        if (trip.transitTimeMode == TransitTimeMode.NOW) return Planned(clock.leavingNow(trip))
        val isAhead = trip.transitAnchorTime?.let { OffsetDateTime.parse(it).toInstant() < clock.instant() } == false
        if (isAhead && !isRideGone) return Planned(clock.withChosenTimeThere(trip))
        return Planned(
            plan = clock.leavingNow(trip.copy(transitTimeMode = TransitTimeMode.NOW, transitAnchorTime = null)),
            notice = if (isAhead) PreviewCopy.LEAVES_NOW else SavedTripCopy.TIME_PASSED,
        )
    }

    /**
     * Where the user is, or null when that is not known or no good place to set out from: too far
     * for the way they travel, as when a trip is looked at from home, or served by another map.
     */
    private suspend fun positionFor(trip: TourPlan, ahead: List<GeoPoint>, otherwise: GeoPoint): GeoPoint? {
        val here = locate() ?: return null
        val limit = maxOf(trip.mode.reachMeters(), otherwise.metersToNearest(ahead))
        val provider = runCatching { planner.routeProvider(trip.mode, here, trip.selectedPoints) }.getOrNull()
        return here.takeIf { provider == trip.mapProvider && here.metersToNearest(ahead) <= limit }
    }

    private suspend fun locate(): GeoPoint? = withTimeoutOrNull(LOCATE_MILLIS) {
        try {
            locationProvider.currentLocation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // The trip is still planned, and the notice says from where.
        }
    }

    private data class Planned(val plan: TourPlan, val notice: String? = null)

    private companion object {
        const val LOCATE_MILLIS = 8_000L
    }
}

/** Why a saved trip cannot be planned again, in words for the user; null when it can. */
internal fun SavedTour.replanObstacle(): String? = when {
    routingError != null -> SavedTripCopy.CANNOT_RESTORE
    currentProgress().state !in REPLANNABLE_STATES -> DraftCopy.HAS_PROGRESS
    else -> null
}

internal fun SavedTour.currentProgress(): NavigationProgress = progress ?: storedTour.toNavigationProgress()

/** The trip as it is stored, for this app to plan: a trip a map app guided is tried here again first. */
private fun SavedTour.withoutRoute(): TourPlan =
    storedTour.toUnresolvedPlan(plan.mapProvider, plan.regionDataVersion).copy(externalMap = null, legs = emptyList())

/** The trip for a map app when no route service helps; null when it is over and there is nowhere left to go. */
internal fun SavedTour.forMapApp(): TourPlan? =
    progressForMapApp().takeUnless { it.isOver }?.let { withoutRoute().withVisitedStopsFirst(it).forExternalMap() }

/** As far as the user really got: a start that was only counted is still to be reached with a map app. */
internal fun SavedTour.progressForMapApp(): NavigationProgress {
    val progress = currentProgress()
    return if (progress.placesReached(storedTour).isEmpty()) progress.copy(completedPointIds = emptySet()) else progress
}

/** Places the user really got to: a start that was only ticked off when the trip began is none. */
internal fun NavigationProgress.placesReached(stored: StoredTourV2): Set<String> {
    val places = stored.selectedPoints.mapTo(hashSetOf(), PilgrimagePoint::id)
    return completedPointIds.filterTo(linkedSetOf()) { it in places && it != stored.tickedOffStartId }
}

/** What was reached stays reached; the stay or pause the trip was stopped in is over. */
private fun NavigationProgress.onNewRoute(plan: TourPlan): NavigationProgress =
    copy(dwellingUntilEpochMillis = null, isPaused = false, pausedAtEpochMillis = null)
        .afterRouteRefresh(plan.legs.isNotEmpty())

/** Farther from every place than this, the user is not setting out now. */
private fun TravelMode.reachMeters(): Double = when (this) {
    TravelMode.WALK -> 10_000.0
    TravelMode.BIKE -> 30_000.0
    TravelMode.DRIVE, TravelMode.TRANSIT -> 200_000.0
}

private fun GeoPoint.metersToNearest(places: List<GeoPoint>): Double =
    places.minOfOrNull { TourOptimizer.haversineMeters(this, it) } ?: 0.0
