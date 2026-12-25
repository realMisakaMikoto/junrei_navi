package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.StoredRoutingError
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.planner.plannerFailureMessage
import kotlinx.coroutines.CancellationException

/**
 * A trip cannot start or go on. [userText] is what the user reads about it; the message is for the log.
 * [need] is what the user can do about it in the settings of the phone, if anything.
 */
internal class TripRefusedException(val userText: String, cause: Throwable? = null, val need: TripNeed? = null) :
    Exception("The trip can not go on as asked", cause)

/** Runs [write], which keeps how far a trip is, and tells a full or broken storage from guidance that did not start. */
internal inline fun <T> storingStep(write: () -> T): T = try {
    write()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    throw TripRefusedException(NavigationMessageCopy.STEP_NOT_SAVED, failure)
}

/** [saved], as long as this app can lead its way: one that was planned for a map app has no turns to tell. */
internal fun requireGuidable(saved: SavedTour?): SavedTour {
    val trip = saved?.takeIf { it.plan.externalMap == null } ?: throw TripRefusedException(NavigationMessageCopy.NO_TRIP)
    trip.routingError?.let { throw TripRefusedException(storedRoutingErrorMessage(it)) }
    return trip
}

/** What the user has to allow or to switch on before the trip can go on; null where that is not what stopped it. */
internal fun tripNeedOf(throwable: Throwable): TripNeed? = when (throwable) {
    is TripRefusedException -> throwable.need
    is MissingLocationPermissionException -> TripNeed.LOCATION
    is LocationServicesDisabledException -> TripNeed.LOCATION_SWITCH
    else -> null
}

/**
 * One plain sentence for what stopped navigation. What an exception says itself is meant for the
 * log, so a failure nobody foresaw only says that navigation did not start. [isOffline] tells a
 * phone without any network from a service that is out of reach.
 */
internal fun navigationFailureMessage(throwable: Throwable, isOffline: Boolean = false): String = when (throwable) {
    is TripRefusedException -> throwable.userText
    is MissingLocationPermissionException -> PermissionCopy.NAV_LOCATION
    is LocationServicesDisabledException -> MessageCopy.LOCATION_OFF
    is LocationUnavailableException -> NavigationMessageCopy.NO_POSITION
    is ApiException -> plannerFailureMessage(throwable, isOffline)
    // The planner calls everything it does not know a failed search for a route, which this need not be.
    else -> plannerFailureMessage(throwable).takeUnless { it == RouteErrorCopy.FAILED } ?: NavigationMessageCopy.NOT_STARTED
}

/** Whether a look for a route came to nothing because nobody could be reached, and not because there is none. */
internal fun isUnanswered(failure: Exception): Boolean =
    failure is ApiException.Network || failure is ApiException.OwnServer && failure.problem == OwnServerProblem.UNREACHABLE

/** Why a saved trip has no map to be shown on. */
internal fun storedRoutingErrorMessage(error: StoredRoutingError): String = when (error) {
    StoredRoutingError.REGION_UNRESOLVED -> RouteErrorCopy.REGION_UNKNOWN
    StoredRoutingError.MIXED_MAP_PROVIDERS -> RouteErrorCopy.MIXED_MAPS
    StoredRoutingError.MIXED_TRANSIT_REGIONS -> RouteErrorCopy.MIXED_TRANSIT
    StoredRoutingError.REGION_DATA_OUTDATED -> RouteErrorCopy.REGION_DATA
}
