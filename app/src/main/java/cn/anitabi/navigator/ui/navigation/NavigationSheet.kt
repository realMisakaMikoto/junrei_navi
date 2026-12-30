package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import cn.anitabi.navigator.ui.planner.nextMapTarget
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.navigation.LiveBusArrivalUi
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.TripNeed
import cn.anitabi.navigator.navigation.liveBusKey
import cn.anitabi.navigator.navigation.withTimesThatHold
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.planner.ExternalMapAction

private val COMPACT_PANEL_HEIGHT = 360.dp
private const val LARGE_FONT_SCALE = 1.5f

/** Going on is what nearly everyone wants at a place, so its button is the wider one. */
private const val GO_ON_WEIGHT = 2f

/** Everything the navigation card can ask for. Defaults do nothing, so tests pass only what they check. */
internal class NavigationActions(
    /** Leaves the screen; navigation keeps running and home offers a way back. Null hides every button for it. */
    val onBack: (() -> Unit)? = null,
    val onStop: () -> Unit = {},
    val onArrived: () -> Unit = {},
    /** Ends the stay at a place and goes on to the next one, or finishes after the last. */
    val onLeaveStop: () -> Unit = {},
    val onRefreshTransit: () -> Unit = {},
    /** Changes the places after the next one. Null where there is nothing to change. */
    val onEditFuture: (() -> Unit)? = null,
    /** Goes on in a map app after the rest of the route could not be planned. */
    val onUseExternalMap: () -> Unit = {},
    val externalTrip: ExternalTripActions = ExternalTripActions(),
    /** Opens the system page for background running. Null hides the one-time tip. */
    val onOpenBackgroundSettings: (() -> Unit)? = null,
    val onDismissBackgroundTip: () -> Unit = {},
    /** Goes on with a trip that waits. */
    val onResume: () -> Unit = {},
    val onConfirmRide: ((String, Int) -> Unit)? = null,
    val onRepeat: (() -> Unit)? = null,
) {
    /** The same without everything that ends the trip or moves it on. */
    fun withoutSteps() = NavigationActions(
        onBack = onBack,
        onRefreshTransit = onRefreshTransit,
        onEditFuture = onEditFuture,
        onOpenBackgroundSettings = onOpenBackgroundSettings,
        onDismissBackgroundTip = onDismissBackgroundTip,
    )
}

/**
 * Card slots for the navigation screen. The header tells what counts right now and stays visible
 * at every card height; the body holds progress, the transit leg and the stop list; the footer
 * keeps the main step within reach wherever the card is open by itself. A window that is too low
 * for all that gives its height as [lowHeight]: there the buttons come right after the header and
 * scroll with the rest, as the header does beside the map. Where the card lies on the banner
 * ([isBannerCovered]), it has what the banner says.
 */
internal fun navigationSlots(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    showTransit: Boolean,
    clock: PlaceClock = PlaceClock(),
    place: CardPlace = CardPlace.BELOW_MAP,
    lowHeight: Dp? = null,
    isBannerCovered: Boolean = false,
    liveBusArrival: LiveBusArrivalUi? = null,
): LayerSlots {
    val hasButtons = hasFooter(plan, state)
    val part = cardPart(plan, state)
    // Below the map the header is all there is of a closed card, so it stays where it is.
    val scrollsHeader = lowHeight != null && place == CardPlace.BESIDE_MAP
    return LayerSlots(
        header = {
            when {
                scrollsHeader -> Unit
                lowHeight == null -> NavigationHeader(plan, state, actions, clock, place)
                // Long names would leave no room for the buttons below it, or for the banner above the card.
                else -> Column(Modifier.heightIn(max = lowHeight / 2).verticalScroll(rememberPartScroll(part))) {
                    NavigationHeader(plan, state, actions, clock, place)
                }
            }
        },
        body = {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberPartScroll(part))
                    .testTag(TestTags.NAVIGATION_CONTROL_PANEL),
            ) {
                if (scrollsHeader) NavigationHeader(plan, state, actions, clock, place)
                if (lowHeight != null && hasButtons) {
                    // Below the map they begin at the very top: a half-open card shows no more than one line of them.
                    val top = if (scrollsHeader) Space.xs else 0.dp
                    Column(Modifier.padding(top = top, bottom = Space.m)) { NavigationFooter(plan, state, actions) }
                }
                NavigationBody(plan, state, actions, showTransit, clock, place, isBannerCovered, liveBusArrival)
            }
        },
        footer = if (hasButtons && lowHeight == null) ({ NavigationFooter(plan, state, actions) }) else null,
    )
}

/**
 * A group label sits lower in its row than the row's middle, because it keeps more room above
 * it than below; an action beside it drops by half the difference to stand on the same line.
 */
private val LABEL_DROP = (Space.xl - Space.s) / 2

/**
 * The navigation card on its own, without the map. Kept for the presentation tests and any
 * caller that lays the card out itself. Small or large-font panels scroll as one column.
 */
@Composable
internal fun NavigationDetailPanel(
    plan: TourPlan,
    state: NavigationRuntimeState,
    onStop: () -> Unit,
    onArrived: () -> Unit,
    onRefreshTransit: () -> Unit,
    onEditFuture: () -> Unit,
    modifier: Modifier = Modifier,
    transitDetailsScrollable: Boolean,
    fillAvailableHeight: Boolean,
) {
    val actions = NavigationActions(
        onStop = onStop, onArrived = onArrived, onRefreshTransit = onRefreshTransit, onEditFuture = onEditFuture,
    )
    Surface(
        color = LocalAppColors.current.surface,
        shape = Shapes.card,
        modifier = modifier.testTag(TestTags.NAVIGATION_CONTROL_PANEL),
    ) {
        BoxWithConstraints {
            val scrollAll = !fillAvailableHeight || maxHeight < COMPACT_PANEL_HEIGHT ||
                LocalDensity.current.fontScale >= LARGE_FONT_SCALE
            val padded = Modifier.padding(horizontal = Space.l)
            val clock = PlaceClock()
            val place = CardPlace.BESIDE_MAP
            if (scrollAll) {
                Column(
                    (if (fillAvailableHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                        .verticalScroll(rememberScrollState())
                        .then(padded),
                ) {
                    NavigationHeader(plan, state, actions, clock, place)
                    NavigationBody(plan, state, actions, transitDetailsScrollable, clock, place)
                    if (hasFooter(plan, state)) NavigationFooter(plan, state, actions)
                }
            } else {
                Column(Modifier.fillMaxSize().then(padded)) {
                    NavigationHeader(plan, state, actions, clock, place)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        NavigationBody(plan, state, actions, transitDetailsScrollable, clock, place)
                    }
                    if (hasFooter(plan, state)) NavigationFooter(plan, state, actions)
                }
            }
        }
    }
}

@Composable
private fun NavigationBody(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    showTransit: Boolean,
    clock: PlaceClock,
    place: CardPlace,
    isBannerCovered: Boolean = false,
    liveBusArrival: LiveBusArrivalUi? = null,
) {
    val kind = navigationKind(plan, state)
    val isGuided = isGuided(state)
    CardNews(plan, state, if (isBannerCovered) navigationBanner(plan, state) else null)
    if (isGuided && kind != NavigationKind.TRANSIT) cn.anitabi.navigator.ui.journal.NavigationDayTools(plan, state)
    if (state.offersExternalMap) {
        val target = plan.nextMapTarget(state.progress?.completedPointIds.orEmpty())
        val opening = remember(plan.id, target) { androidx.compose.runtime.mutableStateOf(false) }
        if (state.isRunning) {
            OutlineButton(
                cn.anitabi.navigator.ui.copy.CommonCopy.RETRY, actions.onRefreshTransit,
                Modifier.fillMaxWidth().padding(top = Space.m), enabled = !state.isRerouting,
            )
        }
        if (target != null) {
            ExternalMapAction({ opening.value = true })
            if (opening.value) cn.anitabi.navigator.navigation.OpenMap(target) { opening.value = false }
        }
        if (!state.isRunning && plan.orderedPoints.size > 1) {
            cn.anitabi.navigator.ui.design.TextAction("按行程逐段导航", actions.onUseExternalMap, Modifier.fillMaxWidth())
        }
    }
    if (kind == NavigationKind.ROAD && isGuided && !hasArrivalAtHand(plan, state)) {
        OutlineButton(
            NavigationCopy.I_ARRIVED,
            onClick = actions.onArrived,
            enabled = state.progress?.state == NavigationState.NAVIGATING,
            icon = Icons.Rounded.Flag,
            modifier = Modifier.fillMaxWidth().padding(top = Space.m),
        )
    }
    if (saysHowToControl(plan, state)) ExternalTripSettings()
    // At a place the user has seen it on the way there.
    if (!showsTipInHeader(plan, state, place) && kind != NavigationKind.AT_STOP) BackgroundTip(state, actions)
    if (showTransit) RideOfTrip(plan, state, clock, liveBusArrival, actions)
    if (isGuided && kind == NavigationKind.TRANSIT) cn.anitabi.navigator.ui.journal.NavigationDayTools(plan, state)
    if (isGuided && plan.externalMap == null && actions.onRepeat != null) {
        TextAction("重听导航提示", actions.onRepeat, Modifier.fillMaxWidth())
        GuidanceBallSetting()
    }
    PlacesOfTrip(plan, state, actions.onEditFuture.takeIf { plan.schedule == null })
    if (!showsHeaderOnly(plan, state, place)) RouteCredits(plan, Modifier.padding(top = Space.l, bottom = Space.m))
    val leave = actions.onBack
    if (leave != null && isGuided && plan.externalMap == null) TextAction(NavigationCopy.KEEP_RUNNING, leave)
}

/**
 * What is going on, as far as neither the header nor the banner says it, and how much of the trip is
 * done. Nobody sees a [covered] banner, so what it says comes first here.
 */
@Composable
private fun CardNews(plan: TourPlan, state: NavigationRuntimeState, covered: NavigationBanner?) {
    val polite = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (covered != null) {
        // A distance changes every second, so only what the trip waits for is announced, as on the banner.
        bannerInWords(covered, plan, state)?.let { WhatToDo(it, if (covered.sign == BannerSign.Wait) polite else Modifier) }
    }
    if (!headerSaysStatus(plan, state, rememberNow(state.remainingDistanceMeters))) {
        navigationStatusLine(plan, state)?.let { line ->
            Text(line, color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
    cardInstruction(plan, state)?.let { WhatToDo(it, polite) }
    val total = plan.selectedPoints.size
    if (total > 0) {
        val completed = plan.reachedCount(state.progress)
        InkProgress(
            Modifier.padding(top = Space.m).semantics { stateDescription = NavigationCopy.progress(completed, total) },
            fraction = completed.toFloat() / total,
        )
    }
    covered?.note?.let { Notice(it.text, polite, warning = it.isWarning) }
    cardNotices(plan, state).forEach { Notice(it, polite) }
    state.errorMessage?.let { ProblemNotice(it, state.needs) }
    // The trip goes on without it, so the state has no error for this.
    if (state.isRunning && state.isExactLocationMissing) ProblemNotice(ExternalMapCopy.NEED_PRECISE_LOCATION, TripNeed.EXACT_LOCATION)
}

/** A trip in a map app is controlled from there, and one that was just to go on in one needs the same for that. */
internal fun saysHowToControl(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    !state.isTripOver && (plan.externalMap != null || state.needs == TripNeed.CONTROL)

@Composable
private fun WhatToDo(words: String, modifier: Modifier) =
    Text(words, modifier.padding(top = Space.xs), color = LocalAppColors.current.ink, style = MaterialTheme.typography.bodyLarge)

/** The ride ahead or under way with its timetable, and the way to new times. */
@Composable
private fun RideOfTrip(
    plan: TourPlan,
    state: NavigationRuntimeState,
    clock: PlaceClock,
    liveBusArrival: LiveBusArrivalUi?,
    actions: NavigationActions,
) {
    val waiting = waitingBusLeg(plan, state)
    val live = liveBusArrival?.takeIf { waiting?.liveBusKey() == it.legKey }
    val card = cardRide(plan, state)
    val part = if (state.isRunning && state.progress?.state == NavigationState.NAVIGATING)
        plan.legsToNextPlace(state.progress.legIndex) else emptyList()
    if (card == null && part.firstOrNull()?.mode == cn.anitabi.navigator.core.model.TravelMode.WALK) {
        WalkTimeline(part.sameWalk(), state, Modifier.padding(top = Space.m))
    }
    card?.let { ride ->
        val now = rememberNow()
        val nextBus = waiting?.takeIf { it.transit == ride.details }
        TransitJourneyDetails(
            ride.copy(details = ride.details.withTimesThatHold(state, now)),
            now,
            Modifier.padding(top = Space.l).clip(Shapes.card).background(LocalAppColors.current.surfaceMuted)
                .padding(horizontal = Space.l),
            plan = plan,
            current = state,
            ahead = part,
            onConfirm = actions.onConfirmRide,
            durationSeconds = nextBus?.durationSeconds?.takeIf { it.isFinite() && it > 0 },
            forecast = nextBus?.let { bus ->
                { inTimetable ->
                    BusForecast(live, clock)
                    if (inTimetable) BusArrivalAction(bus)
                }
            },
            saysLocalTime = rideNamesItsClock(plan, state, clock, now),
            paint = remember(plan.legs) { TripPaints(plan.legs) }.of(ride.details),
        )
    }
    if (waiting != null) BusArrivalAction(waiting)
    // Only guidance can look up new times, and at a place the new route would end the stay.
    if (isGuided(state) && TransitRefreshPolicy.canBeAskedFor(plan, state.progress?.state)) {
        OutlineButton(
            NavigationCopy.REFRESH_TRANSIT,
            onClick = actions.onRefreshTransit,
            enabled = !state.isRerouting,
            modifier = Modifier.fillMaxWidth().padding(top = Space.s),
        )
    }
}

/** Every place of the trip in its order, also those reached before the way was planned again. */
@Composable
private fun PlacesOfTrip(plan: TourPlan, state: NavigationRuntimeState, onEditFuture: (() -> Unit)?) {
    val reached = state.progress?.completedPointIds.orEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(NavigationCopy.STOPS, Modifier.weight(1f))
        if (onEditFuture != null) TextAction(NavigationCopy.EDIT_FUTURE, onEditFuture, Modifier.offset(y = LABEL_DROP))
    }
    TripStopList(
        points = plan.placesInOrder(reached),
        completedIds = reached,
        ends = plan.endsOnTheWay(),
        currentId = headedForId(plan, state).takeUnless { state.isTripOver },
    )
}

/** Shown once: navigation stops when the phone locks unless the system lets it run. */
@Composable
internal fun BackgroundTip(state: NavigationRuntimeState, actions: NavigationActions) {
    val onOpen = actions.onOpenBackgroundSettings ?: return
    if (!isGuided(state)) return
    Column(Modifier.fillMaxWidth().padding(top = Space.s)) {
        Notice(PermissionCopy.BACKGROUND_TIP)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(PermissionCopy.NOT_NOW, actions.onDismissBackgroundTip)
            TextAction(SettingsCopy.OPEN_SYSTEM_SETTINGS, onOpen)
        }
    }
}

/** On the road the buttons stand in the header. */
private fun hasFooter(plan: TourPlan, state: NavigationRuntimeState): Boolean =
    navigationKind(plan, state) != NavigationKind.ROAD || !isGuided(state)

@Composable
private fun NavigationFooter(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions) {
    val progress = state.progress
    val kind = navigationKind(plan, state)
    val fill = Modifier.fillMaxWidth()
    when {
        // The end looks the same, whoever has led the way.
        state.isTripOver -> InkButton(NavigationCopy.BACK_HOME, onClick = actions.onStop, modifier = fill)
        plan.externalMap != null && progress != null -> ExternalTripFooter(plan, progress, state.isRunning, actions.externalTrip)
        !state.isRunning -> RecoverFooter(state, actions)
        kind == NavigationKind.AT_STOP -> StopFooter(plan, state, actions)
        else -> InkButton(
            NavigationCopy.ARRIVED,
            onClick = actions.onArrived,
            enabled = progress?.state == NavigationState.NAVIGATING,
            icon = Icons.Rounded.Flag,
            modifier = fill,
        )
    }
}

/** On to the next place in one step; after the last one the same step finishes the trip. */
@Composable
private fun StopFooter(plan: TourPlan, state: NavigationRuntimeState, actions: NavigationActions) {
    val fill = Modifier.fillMaxWidth()
    when {
        // A trip that still waits for its route can not lead on.
        plan.legs.isEmpty() -> EndButton(actions, fill)
        nextStop(plan, state) == null ->
            InkButton(NavigationCopy.FINISH, onClick = actions.onLeaveStop, icon = Icons.Rounded.Check, modifier = fill)
        // In large text the wider button would leave the other one no room for its two characters.
        isLargeText() -> ButtonRow {
            EndButton(actions)
            GoOnButton(actions)
        }
        else -> Row(fill, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            EndButton(actions, Modifier.weight(1f))
            GoOnButton(actions, Modifier.weight(GO_ON_WEIGHT))
        }
    }
}

@Composable
private fun EndButton(actions: NavigationActions, modifier: Modifier = Modifier) =
    OutlineButton(NavigationCopy.END_NOW, onClick = actions.onStop, modifier = modifier,
        icon = Icons.Rounded.StopCircle, warning = true)

@Composable
private fun GoOnButton(actions: NavigationActions, modifier: Modifier = Modifier) =
    InkButton(NavigationCopy.GO_ON, onClick = actions.onLeaveStop, icon = Icons.AutoMirrored.Rounded.ArrowForward, modifier = modifier)
