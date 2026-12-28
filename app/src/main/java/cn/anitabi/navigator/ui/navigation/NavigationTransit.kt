package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.planner.plainLine
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.planner.RideRows
import cn.anitabi.navigator.ui.planner.RideSetting
import java.time.Instant

/**
 * The timetable of a ride: its line, its direction, the stops to get on and off and what is
 * between them. [saysLocalTime] names whose time the first of its times is, where nothing above
 * has said so.
 */
@Composable
internal fun TransitJourneyDetails(
    ride: CardRide,
    now: Instant,
    modifier: Modifier = Modifier,
    saysLocalTime: Boolean = false,
    paint: LinePaint? = null,
    plan: TourPlan? = null,
    durationSeconds: Double? = null,
    forecast: (@Composable (inTimetable: Boolean) -> Unit)? = null,
    current: NavigationRuntimeState? = null,
    ahead: List<TourLeg> = emptyList(),
    onConfirm: ((String, Int) -> Unit)? = null,
) {
    val firstWalk = ahead.takeWhile { it.mode == TravelMode.WALK }
    val lastWalk = ahead.dropWhile { !it.isRide() }.drop(1).takeWhile { it.mode == TravelMode.WALK }
    val marker = current?.rideProgress?.takeIf { ride.isUnderWay && it.legIndex == current.progress?.legIndex }
    Column(modifier.fillMaxWidth().padding(vertical = Space.m)) {
        if (!ride.isUnderWay) {
            Text(NavigationCopy.NEXT_RIDE, color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
        }
        if (firstWalk.isNotEmpty()) WalkTimeline(firstWalk, current)
        RideRows(
            ride.details, now, paint, above = if (firstWalk.isNotEmpty()) plainLine() else null,
            below = if (lastWalk.isNotEmpty()) plainLine() else null,
            plan = plan,
            setting = RideSetting(
                cursor = marker,
                isOnBoard = ride.isUnderWay,
                durationSeconds = durationSeconds,
                forecast = forecast,
                saysLocalTime = saysLocalTime,
                // The banner says that the ride under way does not run; of one that is still ahead only the card can.
                cancelledWords = NavigationCopy.CANCELLED.takeUnless { ride.isUnderWay },
            ),
        )
        if (lastWalk.isNotEmpty()) WalkTimeline(lastWalk, null)
        if (marker != null && current.rideKey != null && onConfirm != null) {
            RideCorrection(ride.details, marker, current.rideKey, onConfirm)
        }
    }
}
