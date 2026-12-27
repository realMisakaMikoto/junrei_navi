package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.RideToFollow
import cn.anitabi.navigator.core.navigation.hasLeft
import cn.anitabi.navigator.core.navigation.rideToFollow
import cn.anitabi.navigator.core.navigation.withNewsOf
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.planner.minutesLate
import cn.anitabi.navigator.ui.planner.standing
import java.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.CancellationException

/** A change of fewer minutes than this is shown, but not worth saying aloud. */
private const val LEAST_MINUTES_TO_SAY = 2

/** [plan] with what is known now about its rides from [ride] on. Null where nobody could be asked. */
internal suspend fun TourPlanner.planWithNewsOf(plan: TourPlan, ride: RideToFollow): TourPlan? = try {
    plan.withNewsOf(wayAsItRuns(plan, ride.legIndex, ride.plannedDepartureMillis), ride.legIndex)
} catch (exception: CancellationException) {
    throw exception
} catch (_: Exception) {
    // The user did not ask, and the trip goes on by the times it has.
    null
}

/**
 * What to say aloud of the ride ahead after its times have changed from [before] to [after]: that
 * it is late now, or later than before, and what the railway has announced since. Null for no news.
 */
internal fun rideNews(before: TourPlan, after: TourPlan, progress: NavigationProgress, now: Instant = Instant.now()): String? {
    val legIndex = after.rideToFollow(progress, now.toEpochMilli())?.legIndex ?: return null
    val old = before.legs[legIndex].transit ?: return null
    val new = after.legs[legIndex].transit ?: return null
    val isOnBoard = progress.state == NavigationState.NAVIGATING && progress.legIndex == legIndex && new.hasLeft(now.toEpochMilli())
    val change = abs((new.minutesLate(isOnBoard) ?: 0) - (old.minutesLate(isOnBoard) ?: 0))
    val standing = new.standing(now, isOnBoard)?.takeIf { change >= LEAST_MINUTES_TO_SAY }?.words
    val announced = new.notices.map { it.title }.filterNot { title -> old.notices.any { it.title == title } }.firstOrNull()
    val news = listOfNotNull(standing?.let { "${new.rideName()} $it" }, announced)
    return news.joinToString("，").ifEmpty { null }
}
