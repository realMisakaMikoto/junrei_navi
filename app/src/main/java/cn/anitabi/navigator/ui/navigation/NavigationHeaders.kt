package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.planner.formatTransitTime
import java.time.LocalTime
import kotlinx.coroutines.delay

/** The part of the card that shows at every height: what there is to know without opening it. */
@Composable
internal fun NavigationHeader(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions) {
    Column(Modifier.fillMaxWidth().padding(bottom = Space.xs).testTag(TestTags.NAVIGATION_HEADER)) {
        when (navigationKind(plan, state)) {
            NavigationKind.AT_STOP -> StopHeader(plan, state)
            NavigationKind.ROAD, NavigationKind.TRANSIT -> if (state.isRunning && !isTerminal(state.progress?.state)) {
                GuidedHeader(plan, state, actions)
            } else {
                PlainHeader(plan, state, actions.onBack.takeUnless { isTerminal(state.progress?.state) })
            }
            NavigationKind.EXTERNAL, NavigationKind.RECOVER -> PlainHeader(plan, state, actions.onBack)
        }
        if (navigationKind(plan, state) == NavigationKind.ROAD) BackgroundTip(state, actions)
    }
}

/** On the way: how long it still takes, how far it is, when the user gets there, and to which place. */
@Composable
private fun GuidedHeader(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions) {
    val glance = navigationGlance(plan, state)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            if (glance == null) {
                Text(
                    navigationStatusLine(plan, state) ?: CommonCopy.LOADING,
                    color = LocalAppColors.current.inkMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = Space.m),
                )
            } else {
                GlanceFigures(glance, rideArrival(plan, state))
            }
        }
        Spacer(Modifier.width(Space.m))
        OutlineButton(NavigationCopy.END_NOW, onClick = actions.onStop)
    }
    PlaceRow(
        navigationTargetName(plan, state)?.let(NavigationCopy::nextStop) ?: navigationHeadline(plan, state),
        plan,
        state,
        MaterialTheme.typography.titleMedium,
        Modifier.padding(top = Space.xs),
    )
    // The card of a ride has the button at its foot all the time: it is open anyway.
    if (navigationKind(plan, state) == NavigationKind.ROAD && isNearStop(plan, state)) {
        InkButton(
            NavigationCopy.ARRIVED,
            onClick = actions.onArrived,
            icon = Icons.Rounded.Flag,
            modifier = Modifier.fillMaxWidth().padding(top = Space.m),
        )
    }
}

/** True when the header shows the status line, for want of figures; the body then leaves it out. */
internal fun headerSaysStatus(plan: TourPlan, state: NavigationRuntimeState): Boolean {
    val isGuided = state.isRunning && !isTerminal(state.progress?.state)
    return when (navigationKind(plan, state)) {
        NavigationKind.AT_STOP -> true
        NavigationKind.ROAD, NavigationKind.TRANSIT -> isGuided && navigationGlance(plan, state) == null
        NavigationKind.EXTERNAL, NavigationKind.RECOVER -> false
    }
}

/** When the timetable says the ride under way gets there. */
private fun rideArrival(plan: TourPlan, state: NavigationRuntimeState): String? =
    activeLeg(plan, state)?.transit?.let { ride -> ride.arrivalTime?.let { formatTransitTime(it, ride.arrivalTimeZone) } }

/** How often the arrival time is worked out again while no new position arrives; it shows minutes. */
private const val CLOCK_TICK_MILLIS = 10_000L

/** The time left is what a traveller asks first; a ride has none to tell, so its distance leads. */
@Composable
private fun GlanceFigures(glance: NavigationGlance, rideArrival: String?) {
    // Standing still leaves the time left unchanged, but the clock moves on and the arrival with it.
    val now by produceState(LocalTime.now(), glance) {
        value = LocalTime.now()
        while (true) {
            delay(CLOCK_TICK_MILLIS)
            value = LocalTime.now()
        }
    }
    val distance = CommonCopy.distance(glance.distanceMeters)
    val seconds = glance.secondsLeft
    val arrival = seconds?.let { arrivalClock(it, now) } ?: rideArrival
    Figure(seconds?.let { CommonCopy.duration(minutesLeft(it)) } ?: distance)
    val details = listOfNotNull(distance.takeIf { seconds != null }, arrival?.let(NavigationCopy::arrival))
    if (details.isNotEmpty()) {
        Text(details.joinToString(" · "), color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** At a place: where the user is, and what comes next. */
@Composable
private fun StopHeader(plan: TourPlan, state: NavigationRuntimeState) {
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
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = Space.xs),
    )
    if (next == null) return
    val way = listOfNotNull(
        modeLabel(next.mode),
        next.seconds?.let { CommonCopy.duration(minutesLeft(it)) },
        next.meters?.let(CommonCopy::distance),
    )
    Text(way.joinToString(" · "), color = c.inkMuted, style = MaterialTheme.typography.bodyMedium)
}

/** A place with how many of the trip's places are done. */
@Composable
private fun PlaceRow(text: String, plan: TourPlan, state: NavigationRuntimeState, style: TextStyle, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val total = plan.selectedPoints.size
    val done = plan.reachedCount(state.progress)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Text(
            text,
            color = c.ink,
            style = style,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alignByBaseline().semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        )
        if (total > 0) {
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
@Composable
private fun PlainHeader(plan: TourPlan, state: NavigationRuntimeState, onBack: (() -> Unit)?) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = Space.xs)) {
            Text(
                plan.anime.nameCn ?: plan.anime.name,
                color = c.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                navigationHeadline(plan, state),
                color = c.ink,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        if (onBack != null) IconAction(Icons.Rounded.Close, CommonCopy.BACK, onBack)
    }
}
