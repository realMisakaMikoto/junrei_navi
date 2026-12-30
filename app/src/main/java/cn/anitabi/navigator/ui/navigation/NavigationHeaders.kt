package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.RideProgress
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.Figure
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.nameLines
import cn.anitabi.navigator.ui.planner.TransitStrip
import java.time.Instant

/** A place can have a long name, and with large text little of it fits a line. */
private const val MAX_NAME_LINES = 3

/** The part of the card that shows at every height: what there is to know without opening it. */
@Composable
internal fun NavigationHeader(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    clock: PlaceClock,
    place: CardPlace,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = Space.xs).testTag(TestTags.NAVIGATION_HEADER)) {
        when (navigationKind(plan, state)) {
            NavigationKind.AT_STOP -> StopHeader(plan, state, clock)
            NavigationKind.ROAD, NavigationKind.TRANSIT ->
                if (isGuided(state)) GuidedHeader(plan, state, actions, clock) else PlainHeader(plan, state, actions.onBack)
            NavigationKind.EXTERNAL, NavigationKind.RECOVER -> PlainHeader(plan, state, actions.onBack)
        }
        if (showsTipInHeader(plan, state, place)) BackgroundTip(state, actions)
        if (showsHeaderOnly(plan, state, place)) RouteCredits(plan, Modifier.padding(top = Space.xs))
    }
}

/** On the way: how long it still takes, how far it is, when the user gets there, and to which place. */
@Composable
private fun GuidedHeader(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions, clock: PlaceClock) {
    val now = rememberNow(state.remainingDistanceMeters)
    val glance = placeGlance(plan, state, now)
    val wait = rideWait(plan, state, now)
    if (navigationKind(plan, state) == NavigationKind.TRANSIT) {
        TransitStrip(plan, Modifier.padding(bottom = Space.s), state.progress?.legIndex ?: 0, showCurrent = state.isRunning)
        state.connectionNotice?.let { Text(it, color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyMedium) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            if (glance != null) {
            GlanceFigures(glance, wait, clock, now, shortWalk = plan.mode == TravelMode.TRANSIT)
            } else {
                val words = navigationStatusLine(plan, state) ?: CommonCopy.LOADING.takeIf { plan.legs.isEmpty() }
                if (words != null) {
                    Text(
                        words,
                        color = LocalAppColors.current.inkMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = Space.m),
                    )
                }
            }
        }
        Spacer(Modifier.width(Space.m))
        OutlineButton(NavigationCopy.END_NOW, onClick = actions.onStop, icon = Icons.Rounded.StopCircle, warning = true)
    }
    if (wait != null) RideAhead(wait, remember(plan.legs) { TripPaints(plan.legs) }.of(wait.ride), clock, now)
    val ride = state.rideProgress?.takeIf { it.legIndex == state.progress?.legIndex }
    val place = when {
        ride != null -> ride.heading()
        cardRide(plan, state)?.isUnderWay == false -> cardRide(plan, state)?.details?.departureStop?.let { "上车站 $it" }
        else -> null
    }
    PlaceRow(
        place ?: headedForName(plan, state)?.let(NavigationCopy::nextStop) ?: NavigationCopy.BACK_TO_START,
        plan,
        state,
        MaterialTheme.typography.titleMedium,
        Modifier.padding(top = Space.xs),
        onVehicle = ride,
    )
    // The card of a ride has the button at its foot all the time: it is open anyway.
    if (navigationKind(plan, state) == NavigationKind.ROAD && hasArrivalAtHand(plan, state)) {
        InkButton(
            NavigationCopy.ARRIVED,
            onClick = actions.onArrived,
            icon = Icons.Rounded.Flag,
            modifier = Modifier.fillMaxWidth().padding(top = Space.m),
        )
    }
}

/** True when the header shows the status line, for want of figures; the body then leaves it out. */
internal fun headerSaysStatus(plan: TourPlan, state: NavigationRuntimeState, now: Instant): Boolean = when (navigationKind(plan, state)) {
    NavigationKind.AT_STOP -> true
    NavigationKind.ROAD, NavigationKind.TRANSIT -> isGuided(state) && placeGlance(plan, state, now) == null
    NavigationKind.EXTERNAL, NavigationKind.RECOVER -> false
}

/** The time to the next place is what a traveller asks first; where nobody can tell it, the distance leads. */
@Composable
private fun GlanceFigures(glance: PlaceGlance, wait: RideWait?, clock: PlaceClock, now: Instant, shortWalk: Boolean) {
    val distance = glance.distanceMeters?.let { if (shortWalk) CommonCopy.walkingDistance(it) else CommonCopy.distance(it) }
    val time = glance.secondsLeft?.let { CommonCopy.duration(minutesLeft(it)) }
    Figure(time?.let { if (glance.isExact) it else NavigationCopy.about(it) } ?: distance.orEmpty())
    val arrival = glance.arrival(clock, now)
    val waiting = wait?.waitingWorthTelling?.takeIf { time != null && glance.isExact }
    val details = listOfNotNull(
        distance.takeIf { time != null },
        arrival?.let(NavigationCopy::arrival),
        waiting?.let { NavigationCopy.waiting(CommonCopy.duration(it.toMinutes().toInt())) },
    )
    if (details.isNotEmpty()) {
        Text(details.joinToString(" · "), color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Which ride comes next, when it leaves, and when to set out for it: also with the card closed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RideAhead(wait: RideWait, paint: LinePaint?, clock: PlaceClock, now: Instant) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = Space.xs).testTag(TestTags.NAVIGATION_RIDE_AHEAD).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        LineBadge(wait.ride.rideName(), paint)
        Text(wait.inWords(clock, now), color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyMedium)
    }
}

/** At a place: where the user is, and what comes next. */
@Composable
private fun StopHeader(plan: TourPlan, state: NavigationRuntimeState, clock: PlaceClock) {
    val c = LocalAppColors.current
    PlaceRow(
        stayingAt(plan, state)?.let(NavigationCopy::arrivedAt) ?: NavigationCopy.STATE_DWELLING,
        plan,
        state,
        MaterialTheme.typography.titleLarge,
    )
    // A trip that still waits for its route can not tell what comes next.
    if (plan.legs.isEmpty()) return
    val next = nextStop(plan, state)
    Text(
        when {
            next == null -> NavigationCopy.LAST_STOP
            next.name == null -> NavigationCopy.BACK_TO_START
            else -> NavigationCopy.nextStop(next.name)
        },
        color = if (next == null) c.inkMuted else c.ink,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = MAX_NAME_LINES,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = Space.xs),
    )
    if (next == null) return
    Text(wayToNext(plan, next, clock, rememberNow()), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
}

/** A place with how many of the trip's places are done. */
@Composable
private fun PlaceRow(
    text: String, plan: TourPlan, state: NavigationRuntimeState, style: TextStyle, modifier: Modifier = Modifier,
    onVehicle: RideProgress? = null,
) {
    val c = LocalAppColors.current
    val total = plan.selectedPoints.size
    val done = plan.reachedCount(state.progress)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Text(
            text,
            color = c.ink,
            style = style,
            maxLines = MAX_NAME_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alignByBaseline().semantics {
                heading()
                if (onVehicle == null) liveRegion = LiveRegionMode.Polite
            },
        )
        if (onVehicle != null) {
            onVehicle.remaining?.let { n ->
                Text(
                    if (n == 0) "请下车" else "还剩 $n 站",
                    color = c.location, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.alignByBaseline(),
                )
            }
        } else if (total > 0) {
            Text(
                NavigationCopy.done(done, total),
                color = c.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.alignByBaseline().semantics { contentDescription = NavigationCopy.progress(done, total) },
            )
        }
    }
}

/** A trip that waits, is over, or is guided by a map app: its name and what is going on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlainHeader(plan: TourPlan, state: NavigationRuntimeState, onBack: (() -> Unit)?) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = Space.xs)) {
            Text(
                plan.schedule?.title?.takeIf(String::isNotBlank) ?: plan.anime.nameCn ?: plan.anime.name,
                color = c.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = nameLines(),
                overflow = TextOverflow.Ellipsis,
            )
            val counts = state.progress?.takeIf { it.state == NavigationState.COMPLETED }
                ?.let { NavigationCopy.completionCounts(plan, it) }.orEmpty()
            Text(
                if (counts.isEmpty()) navigationHeadline(plan, state) else NavigationCopy.DAY_ENDED,
                color = c.ink,
                style = MaterialTheme.typography.titleLarge,
                maxLines = MAX_NAME_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
            if (counts.isNotEmpty()) FlowRow(
                Modifier.fillMaxWidth().padding(top = Space.xs).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(Space.m),
                verticalArrangement = Arrangement.spacedBy(Space.xxs),
            ) {
                counts.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, color = c.ink) }
            }
        }
        // Once the trip is over, the button at the foot leads home.
        if (onBack != null && !state.isTripOver) IconAction(Icons.Rounded.Close, CommonCopy.BACK, onBack)
    }
}
