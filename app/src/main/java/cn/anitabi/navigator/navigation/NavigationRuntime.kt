package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.Boarding
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.LocationFixQuality
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.PRECISE_FIX_ACCURACY_METERS
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.navigation.locationFixQuality
import cn.anitabi.navigator.core.navigation.withTimesThatHold
import cn.anitabi.navigator.core.navigation.withoutTimes
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What a trip can not go on without, and only the user can allow or switch on. */
enum class TripNeed {
    /** That the app may know the position. */
    LOCATION,

    /** That it may know the exact one: a trip in a map app notices arrivals by nothing else. Guidance in the app goes on without it. */
    EXACT_LOCATION,

    /** The phone's own location switch, whatever the app is allowed. */
    LOCATION_SWITCH,

    /** The floating window or the notification: without either nobody could stop a trip in a map app. */
    CONTROL,
}

data class NavigationRuntimeState(
    val plan: TourPlan? = null,
    val progress: NavigationProgress? = null,
    val currentLocation: GeoPoint? = null,
    /** What there is to do right now, or what the app is busy with. Empty when [errorMessage] says it all. */
    val instruction: String = "",
    val remainingDistanceMeters: Double = 0.0,
    val currentTargetDistanceMeters: Double? = null,
    val isRunning: Boolean = false,
    val isRerouting: Boolean = false,
    val connectionNotice: String? = null,
    val errorMessage: String? = null,
    /** The rest of the route could not be planned here, and a map app may do better. */
    val offersExternalMap: Boolean = false,
    /** How exact [currentLocation] is, in meters; null when nobody said. */
    val currentLocationAccuracyMeters: Double? = null,
    /** [currentLocation] may be old: no fix has renewed it for a while, or nobody looked for one. */
    val isLocationStale: Boolean = false,
    /** A fix that at least tells the station has been waited for in vain for so long that the trip goes on by its timetable where it can. */
    val isLocationLost: Boolean = false,
    /** The app may only know roughly where the phone is. Guidance goes on, but no such position is exact enough for it. */
    val isExactLocationMissing: Boolean = false,
    /** The turn ahead on a road; null on rides, at places and where the route has no steps. */
    val guidance: Guidance? = null,
    /** Where on the leg under way the user is; null before the first position that tells it. */
    val routePosition: RoutePosition? = null,
    /** The app looks for the position or plans the way: nothing moves yet, and nothing is wrong. */
    val isPreparing: Boolean = false,
    /** What the trip waits for the user to allow or to switch on. [errorMessage] says so. */
    val needs: TripNeed? = null,
    /** The rides of the route are gone and no others were found, so no clock moves the trip on. */
    val hasOldTimes: Boolean = false,
    /** The user is on a ride that left before the planned one, so that one's times tell nothing of them. */
    val isOnEarlierRide: Boolean = false,
    /** What the positions say about the user and the ride under way, or the next one. */
    val boarding: Boarding = Boarding.UNKNOWN,
    val rideProgress: cn.anitabi.navigator.core.navigation.RideProgress? = null,
    val rideKey: String? = null,
) {
    /** A service has the trip in hand: it leads the way, or gets ready to. */
    val isInHand: Boolean get() = isRunning || isPreparing

    /** The trip that a service has in hand. */
    val idInHand: String? get() = plan?.id.takeIf { isInHand }

    /** The map draws such a position as a rough one: it is old, or it only tells the station. */
    val isLocationApproximate: Boolean
        get() = isLocationStale || (currentLocationAccuracyMeters ?: 0.0) > PRECISE_FIX_ACCURACY_METERS
}

/** This ride of the trip with no more times than hold for whoever [state] is about. */
internal fun TransitLegDetails.withTimesThatHold(state: NavigationRuntimeState, now: Instant): TransitLegDetails =
    if (state.isOnEarlierRide) withoutTimes() else withTimesThatHold(state.hasOldTimes, now.toEpochMilli())

/** Shows a fix that at least tells the station; a coarser one leaves the shown position alone. */
internal fun NavigationRuntimeState.withFix(coordinate: GeoPoint, accuracyMeters: Double): NavigationRuntimeState =
    if (locationFixQuality(accuracyMeters) == LocationFixQuality.UNUSABLE) {
        this
    } else {
        copy(
            currentLocation = coordinate,
            currentLocationAccuracyMeters = accuracyMeters,
            isLocationStale = false,
            isLocationLost = false,
        )
    }

/** A message and what it asks of the user come and go together. */
internal fun NavigationRuntimeState.withMessage(text: String?, needs: TripNeed? = null): NavigationRuntimeState =
    copy(errorMessage = text, needs = needs)

/** The user has allowed or switched on what [need] asked for, so nothing is said of it any more. */
internal fun NavigationRuntimeState.withNeedMet(need: TripNeed): NavigationRuntimeState =
    if (needs == need) withMessage(null) else this

/** Keeps the position [other] shows, with how exact and how old it is. */
internal fun NavigationRuntimeState.withPositionOf(other: NavigationRuntimeState): NavigationRuntimeState = copy(
    currentLocation = other.currentLocation,
    currentLocationAccuracyMeters = other.currentLocationAccuracyMeters,
    isLocationStale = other.isLocationStale,
    isLocationLost = other.isLocationLost,
)

/**
 * What [plan] takes over of this when it begins. Unless a service watches it, the position may be hours
 * old. That of the same trip stays as such, so that the map does not move when the trip goes on; that of
 * another trip can be a town away.
 */
internal fun NavigationRuntimeState.asTakenOverBy(plan: TourPlan): NavigationRuntimeState = when {
    isInHand -> this
    this.plan?.id == plan.id -> withPositionUnwatched()
    else -> withPositionOf(NavigationRuntimeState())
}

/** Nobody looks for the position any more, so the map does not show the last one as if the user were there now. */
internal fun NavigationRuntimeState.withPositionUnwatched(): NavigationRuntimeState = copy(isLocationStale = true)

/** Time went by without a new fix, and when [isLost] a long time. A position that was old before stays so: only a fix ends that. */
internal fun NavigationRuntimeState.withoutNewFix(isLost: Boolean): NavigationRuntimeState =
    copy(isLocationStale = isLocationStale || isLost, isLocationLost = isLost)

/** Takes what the engine says about the position: the fix [update] brings, if any, and whether it is old. */
internal fun NavigationRuntimeState.withPositionFrom(update: NavigationUpdate): NavigationRuntimeState {
    val fix = update.currentLocation ?: return copy(
        isLocationStale = isLocationStale || update.isLocationStale,
        isLocationLost = update.isLocationLost,
    )
    return copy(
        currentLocation = fix,
        currentLocationAccuracyMeters = update.currentLocationAccuracyMeters,
        isLocationStale = update.isLocationStale,
        isLocationLost = update.isLocationLost,
    )
}

object NavigationRuntime {
    private val mutableState = MutableStateFlow(NavigationRuntimeState())
    val state: StateFlow<NavigationRuntimeState> = mutableState.asStateFlow()

    fun set(value: NavigationRuntimeState) {
        mutableState.value = value
    }

    fun update(transform: (NavigationRuntimeState) -> NavigationRuntimeState) {
        mutableState.update(transform)
    }
}
