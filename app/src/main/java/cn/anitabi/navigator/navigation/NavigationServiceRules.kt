package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.hasWayLeft
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.startAhead
import cn.anitabi.navigator.core.navigation.startLeftOut
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.ProgressCommitResult
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.progressWithStart
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import kotlinx.coroutines.CancellationException

/** Whether a trip that is over and saved may be put away: it is still the one that runs, and nothing newer has begun. */
internal fun shouldFinalizePersistedTerminalNavigation(
    persistedPlan: TourPlan,
    persistedProgress: NavigationProgress,
    expectedGeneration: Long,
    currentGeneration: Long,
    stopping: Boolean,
    currentPlan: TourPlan?,
    currentProgress: NavigationProgress?,
): Boolean =
    persistedProgress.isOver &&
        expectedGeneration == currentGeneration &&
        !stopping &&
        currentPlan == persistedPlan &&
        currentProgress == persistedProgress

/** Comes to the foreground, which Android refuses at times, as in the background. True when it did. */
internal fun tryLocationForegroundPromotion(
    promote: () -> Unit,
    onFailure: (RuntimeException) -> Unit,
): Boolean = try {
    promote()
    true
} catch (exception: RuntimeException) {
    onFailure(exception)
    false
}

/**
 * Whether the user is still without the route that could not be planned again at [failedAt], and has
 * to hear that the old one stays. On a road that ends when they are back on it. A ride has no such
 * moment: there the next part of the way ends it. The way to a start left out is missed until then.
 */
internal fun isStillWithoutNewRoute(plan: TourPlan, failedAt: NavigationProgress, now: NavigationProgress): Boolean = when {
    now.isOver || now.completedPointIds != failedAt.completedPointIds -> false
    plan.startLeftOut(now) != null -> true
    plan.mode == TravelMode.TRANSIT -> now.partOfTheWay == failedAt.partOfTheWay
    else -> now.offRouteSinceEpochMillis != null
}

/**
 * Whether a route that is being looked up is no longer wanted after [update]. One looked up before a
 * place was reached, or before anybody saw where the trip began, leads through other places; one that
 * leads to a station is no use on the ride from there, unless it leads on to a start left out. And no
 * other is asked for as long as somebody waits for that one.
 */
internal fun endsLook(plan: TourPlan, before: NavigationProgress?, update: NavigationUpdate): Boolean =
    update.progress.completedPointIds != before?.completedPointIds ||
        update.hasBoarded && plan.startLeftOut(update.progress) == null

/** The leg the user is on, or the next one once they have finished it. */
private val NavigationProgress.partOfTheWay: Int
    get() = if (state == NavigationState.ARRIVING || state == NavigationState.NEXT_STOP) legIndex + 1 else legIndex

/** What the app says while it plans the way again: to the start first, for a user who set out somewhere else. */
internal fun reroutingWords(plan: TourPlan, progress: NavigationProgress?): String =
    progress?.let { plan.placeName(plan.startLeftOut(it)?.id) }?.let(NavigationMessageCopy::planningWayTo)
        ?: if (plan.mode == TravelMode.TRANSIT) NavigationCopy.REPLANNING else NavigationCopy.REROUTING

/** What it says when that failed at [failedAt] and the old route stays. */
internal fun rerouteFailedWords(plan: TourPlan, failedAt: NavigationProgress): String =
    plan.placeName(plan.startLeftOut(failedAt)?.id)?.let(NavigationMessageCopy::noWayTo) ?: NavigationMessageCopy.REROUTE_FAILED

/**
 * Whether the places left keep their order when the way is planned again. Only somebody who has left
 * a road route may be led on in a better one, and not when they made the order themselves. A transit
 * route is planned again after every stay, and the place a trip begins at stays its first.
 */
internal fun keepsOrder(plan: TourPlan, progress: NavigationProgress): Boolean =
    plan.isOrderByHand || plan.mode == TravelMode.TRANSIT || plan.startAhead(progress) != null

/**
 * Whether the voice may say [sentence]. While another road is looked for the turns of the old one
 * no longer hold, as the banner shows; what has happened does.
 */
internal fun isWorthSaying(plan: TourPlan, sentence: NavigationSentence, isRerouting: Boolean): Boolean =
    sentence.isNews || !isRerouting || plan.mode == TravelMode.TRANSIT

/**
 * Whether guidance that can not begin or go on leaves the trip under way, with a notification that
 * leads back into it. With the phone in a pocket or another app on screen nobody reads what the page
 * says, and the app goes on with the trip by itself once it is opened. With a page of the app on
 * screen the trip is stored as stopped instead, so that it is not tried again at every start.
 */
internal fun leavesWayBack(pagesOnScreen: Int): Boolean = pagesOnScreen == 0

/** How far the trip is shown to be after that, having come to [reached]: as it is stored, whether it [staysUnderWay] or is stopped. */
internal fun TourPlan.progressAfterFailure(reached: NavigationProgress, staysUnderWay: Boolean): NavigationProgress =
    if (staysUnderWay) reached else stoppedAt(reached)

/**
 * [message] says why navigation is not under way, so no instruction stands beside it. A trip that is
 * over with that has nothing to go on with, and so nothing that keeps it from going on either.
 */
internal fun navigationRuntimeAfterFailure(
    previous: NavigationRuntimeState,
    currentPlan: TourPlan?,
    progress: NavigationProgress?,
    message: String,
    needs: TripNeed? = null,
): NavigationRuntimeState {
    val isOver = currentPlan != null && progress?.isOver == true
    return previous.copy(
        plan = currentPlan ?: previous.plan,
        progress = if (currentPlan != null) progress else previous.progress,
        instruction = "",
        isRunning = false,
        isRerouting = false,
        isPreparing = false,
    ).withMessage(message.takeUnless { isOver }, needs.takeUnless { isOver }).withPositionUnwatched()
}

/** Nobody changes a trip so often in a row: a step that is refused again and again can not be stored. */
private const val MAX_REFUSED_STEPS = 3

/**
 * Whether a step was not stored because somebody had changed the trip meanwhile, which loading it anew
 * takes in. After [refusedInARow] steps that does not help, and guidance that begins over and over
 * would keep the phone busy without an end.
 */
internal fun isTripChanged(failure: Exception, refusedInARow: Int): Boolean =
    failure is ConcurrentTourUpdateException && refusedInARow < MAX_REFUSED_STEPS

/** Only a storage that is full is the user's to help with. */
internal fun stepFailureMessage(failure: Exception): String =
    if (failure is ConcurrentTourUpdateException) NavigationMessageCopy.NOT_STARTED else NavigationMessageCopy.PROGRESS_NOT_SAVED

/** As [navigationRuntimeAfterFailure], for a service that could not even begin. */
internal fun navigationRuntimeAfterForegroundPromotionFailure(
    previous: NavigationRuntimeState,
    message: String,
    needs: TripNeed? = null,
): NavigationRuntimeState = previous.copy(
    instruction = "",
    isRunning = false,
    isRerouting = false,
    isPreparing = false,
    errorMessage = message,
    needs = needs,
).withPositionUnwatched()

/**
 * What is shown of [plan] from the tap that starts it until guidance runs: its places, and in
 * [instruction] what the app is busy with. Without [progress] it is what is known of the trip already.
 */
internal fun navigationRuntimeWhilePreparing(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    progress: NavigationProgress? = null,
    instruction: String = NavigationMessageCopy.PREPARING,
): NavigationRuntimeState = NavigationRuntimeState(
    plan = plan,
    progress = progress ?: previous.progressOf(plan),
    instruction = instruction,
    isPreparing = true,
).withPositionOf(previous.asTakenOverBy(plan))

/**
 * What is shown of [plan] while guidance runs, after [update]: where the user is, how far on, and in
 * the words of [sentence] what there is to do. [problem] is what could not be done about the route.
 * [isExactLocationMissing] while the app may only know roughly where the user is.
 */
internal fun navigationRuntimeWhileGuiding(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    update: NavigationUpdate,
    sentence: NavigationSentence = navigationSentence(plan, update),
    isRerouting: Boolean = false,
    problem: String? = null,
    isExactLocationMissing: Boolean = false,
): NavigationRuntimeState = NavigationRuntimeState(
    plan = plan,
    progress = update.progress,
    instruction = sentence.shown,
    remainingDistanceMeters = update.remainingDistanceMeters,
    isExactLocationMissing = isExactLocationMissing && !update.progress.isOver,
    isRunning = !update.progress.isOver,
    isRerouting = isRerouting,
    errorMessage = problem,
    guidance = update.guidance,
    routePosition = update.routePosition,
    hasOldTimes = update.hasOldTimes,
    isOnEarlierRide = update.isOnEarlierRide,
    boarding = update.boarding,
).withPositionOf(previous).withPositionFrom(update)

/** What is shown of [plan] when its service was not started: the trip as it was, and in [message] why it waits. */
internal fun navigationRuntimeAfterRefusedStart(
    previous: NavigationRuntimeState,
    plan: TourPlan,
    message: String,
    progress: NavigationProgress? = null,
    needs: TripNeed? = null,
): NavigationRuntimeState = NavigationRuntimeState(
    plan = plan,
    progress = progress ?: previous.progressOf(plan),
    errorMessage = message,
    needs = needs,
).withPositionOf(previous).withPositionUnwatched()

/**
 * The trip that "结束" means: the one the service holds, or else the one on screen, which can have
 * failed before a service had it. Null when there is none, and when a map app guides the one shown.
 */
internal fun tripToStop(heldTourId: String?, shown: TourPlan?, rememberedTourId: String?): String? = when {
    heldTourId != null -> heldTourId
    shown != null -> shown.id.takeIf { shown.externalMap == null }
    else -> rememberedTourId
}

/**
 * Whether the trip is shown as over instead of being guided: it is, or every place is reached and
 * its route is gone, as when the app was closed during the last stay. There is no way to look for.
 */
internal val SavedTour.hasNothingLeft: Boolean
    get() {
        val progress = progressWithStart
        return progress.isOver || routeNeedsRefresh && !plan.hasWayLeft(progress.completedPointIds)
    }

/**
 * Comes before a service takes up the trip with [tourId]. Only one trip is under way at a time: any
 * other is stored as if the user had ended it, so that it waits among the saved ones and does not
 * begin again by itself when the app is next opened. That it cannot be written does not keep the
 * new trip from beginning; a full storage is told as soon as that one has something to save.
 */
internal suspend fun putAwayOtherTrips(repository: TourRepository, tourId: String) {
    try {
        repository.stopOtherTrips(startedId = tourId)
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        // The next trip that begins puts them away.
    }
}

/** What is shown once the service that had the trip with [tourId] is gone: no turn is ahead, and nothing is being ended any more. */
internal fun navigationRuntimeAfterServiceEnded(previous: NavigationRuntimeState, tourId: String?): NavigationRuntimeState =
    previous.ofTrip(tourId) {
        val words = instruction.takeUnless { isRunning || it == NavigationMessageCopy.STOPPING }.orEmpty()
        copy(instruction = words, isRunning = false, isRerouting = false, isPreparing = false)
    }

/** What is shown of the trip with [tourId] once it is stored as [stopped]; nothing when it was gone already. */
internal fun navigationRuntimeAfterStop(
    previous: NavigationRuntimeState,
    tourId: String,
    stopped: ProgressCommitResult?,
): NavigationRuntimeState = previous.ofTrip(tourId) {
    NavigationRuntimeState(
        plan = stopped?.plan,
        progress = stopped?.progress,
        instruction = when (stopped?.progress?.state) {
            null -> ""
            NavigationState.COMPLETED -> NavigationCopy.finished(stopped.plan, stopped.progress)
            NavigationState.ENDED -> NavigationCopy.ENDED
            else -> NavigationMessageCopy.STOPPED
        },
    ).withPositionOf(previous)
}

/** [change] made to what is shown of the trip with [tourId]. Another trip on screen is in other hands by now. */
internal inline fun NavigationRuntimeState.ofTrip(
    tourId: String?,
    change: NavigationRuntimeState.() -> NavigationRuntimeState,
): NavigationRuntimeState = if (plan != null && plan.id != tourId) this else change()

/** How far [plan] is, as far as it is what is shown. */
internal fun NavigationRuntimeState.progressOf(plan: TourPlan): NavigationProgress? = progress?.takeIf { it.tourId == plan.id }

internal suspend fun completeNavigationCleanup(
    expectedGeneration: Long,
    currentGeneration: () -> Long,
    beforeLeaving: suspend () -> Unit,
    stopService: () -> Unit,
) {
    try {
        beforeLeaving()
    } finally {
        if (expectedGeneration == currentGeneration()) stopService()
    }
}
