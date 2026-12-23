package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.LocationFixQuality
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.PRECISE_FIX_ACCURACY_METERS
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.navigation.locationFixQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
    val errorMessage: String? = null,
    /** The rest of the route could not be planned here, and a map app may do better. */
    val offersExternalMap: Boolean = false,
    /** How exact [currentLocation] is, in meters; null when nobody said. */
    val currentLocationAccuracyMeters: Double? = null,
    /** No fix that at least tells the station has come for a while, so [currentLocation] may be old. */
    val isLocationStale: Boolean = false,
    /** The turn ahead on a road; null on rides, at places and where the route has no steps. */
    val guidance: Guidance? = null,
    /** Where on the leg under way the user is; null before the first exact position. */
    val routePosition: RoutePosition? = null,
    /** The app looks for the position or plans the way: nothing moves yet, and nothing is wrong. */
    val isPreparing: Boolean = false,
    /** The trip can not go on before the user allows the app to know the position. [errorMessage] says so. */
    val needsLocationPermission: Boolean = false,
) {
    /** A service has the trip in hand: it leads the way, or gets ready to. */
    val isInHand: Boolean get() = isRunning || isPreparing

    /** The map draws such a position as a rough one: it is old, or it only tells the station. */
    val isLocationApproximate: Boolean
        get() = isLocationStale || (currentLocationAccuracyMeters ?: 0.0) > PRECISE_FIX_ACCURACY_METERS
}

/** Shows a fix that at least tells the station; a coarser one leaves the shown position alone. */
internal fun NavigationRuntimeState.withFix(coordinate: GeoPoint, accuracyMeters: Double): NavigationRuntimeState =
    if (locationFixQuality(accuracyMeters) == LocationFixQuality.UNUSABLE) {
        this
    } else {
        copy(currentLocation = coordinate, currentLocationAccuracyMeters = accuracyMeters, isLocationStale = false)
    }

/** Keeps the position [other] shows, with how exact and how old it is. */
internal fun NavigationRuntimeState.withPositionOf(other: NavigationRuntimeState): NavigationRuntimeState = copy(
    currentLocation = other.currentLocation,
    currentLocationAccuracyMeters = other.currentLocationAccuracyMeters,
    isLocationStale = other.isLocationStale,
)

/** Takes what the engine says about the position: the fix [update] brings, if any, and whether it is old. */
internal fun NavigationRuntimeState.withPositionFrom(update: NavigationUpdate): NavigationRuntimeState {
    val fix = update.currentLocation ?: return copy(isLocationStale = update.isLocationStale)
    return copy(
        currentLocation = fix,
        currentLocationAccuracyMeters = update.currentLocationAccuracyMeters,
        isLocationStale = update.isLocationStale,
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
