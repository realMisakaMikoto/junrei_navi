package cn.anitabi.navigator.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.navigation.LiveBusArrivalUi
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.navigation.endedExternalTrips
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.journal.NavigationJournalFeedback
import cn.anitabi.navigator.ui.journal.navigationPointSlots
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.tripMapContent
import cn.anitabi.navigator.ui.planner.externalTripNeed
import cn.anitabi.navigator.ui.planner.rememberExternalTripStarter
import cn.anitabi.navigator.ui.settings.openBackgroundSettings
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

@Composable
fun NavigationRoute(
    viewModel: NavigationViewModel,
    availablePoints: List<PilgrimagePoint>,
    onBack: (String?) -> Unit,
    settings: GuidanceSettings = GuidanceSettings(),
    showBackgroundTip: Boolean = false,
    onBackgroundTipDone: () -> Unit = {},
    classify: (GeoPoint) -> TerritoryRegion? = { null },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editState by viewModel.editState.collectAsStateWithLifecycle()
    val busArrival by viewModel.busArrival.collectAsStateWithLifecycle()
    LooksUpBusArrivals(viewModel)
    val plan = state.plan
    // The list of later places is part of this page: left open, it would lie on the page when it is next seen.
    val leave: (String?) -> Unit = { tourId ->
        viewModel.closeFutureEditor()
        onBack(tourId)
    }
    BackHandler { leave(plan?.id) }

    if (plan == null) {
        MissingNavigationState(state.errorMessage, onBack = { leave(null) })
        return
    }
    // Ended in the window over the map app or in the question on top of this page, not by a button here.
    LaunchedEffect(plan.id) { endedExternalTrips.collect { ended -> if (ended == plan.id) leave(ended) } }
    val actions = navigationActions(viewModel, plan, state, availablePoints, { leave(plan.id) }, showBackgroundTip, onBackgroundTipDone)
    val isOnTheRoad = navigationKind(plan, state) == NavigationKind.ROAD && state.isRunning
    if (isOnTheRoad) KeepScreenOn()
    NavigationScreen(plan, state, actions, settings = settings, classify = classify, liveBusArrival = busArrival) { kind, padding, map ->
        NavigationBackground(plan, state, kind, padding, map, settings.isHeadingUp)
    }

    if (editState.isOpen && editState.tourId == plan.id) {
        FutureStopsEditor(
            state = editState,
            onDismiss = viewModel::closeFutureEditor,
            onAdd = viewModel::addFuturePoint,
            onRemove = viewModel::removeFuturePoint,
            onMove = viewModel::moveFuturePoint,
            onSave = viewModel::saveFuturePoints,
        )
    }
}

/** What the card can ask [viewModel] for. Ending the trip leaves the page as well. */
@Composable
private fun navigationActions(
    viewModel: NavigationViewModel,
    plan: TourPlan,
    state: NavigationRuntimeState,
    availablePoints: List<PilgrimagePoint>,
    leave: () -> Unit,
    showBackgroundTip: Boolean,
    onBackgroundTipDone: () -> Unit,
): NavigationActions {
    val context = LocalContext.current
    val sayWhatIsMissing: (String) -> Unit = { message -> viewModel.permissionDenied(message, externalTripNeed(context)) }
    val switchToMapApp = rememberExternalTripStarter(plan.id, onStart = viewModel::useExternalMap, onDenied = sayWhatIsMissing)
    val goOnInMapApp = rememberExternalTripStarter(plan.id, onStart = { viewModel.resume(plan) }, onDenied = sayWhatIsMissing)
    val canEditLaterStops = remember(plan, state.progress, availablePoints) { canEditLaterStops(state, availablePoints) }
    val arrival = rememberManualArrival(plan, state) {
        val latest = viewModel.state.value
        val expected = arrivalKey(plan, state)
        if (expected != null && latest.plan?.let { arrivalKey(it, latest) } == expected) {
            if (plan.externalMap == null) viewModel.markArrived() else viewModel.handOff(cn.anitabi.navigator.navigation.HandoffMode.ARRIVE)
        }
    }
    return NavigationActions(
        onBack = leave,
        onStop = {
            viewModel.stop()
            leave()
        },
        onResume = rememberGoOn(viewModel, plan, state.needs),
        onArrived = arrival,
        onLeaveStop = viewModel::leaveStop,
        onRefreshTransit = viewModel::refreshTransit,
        onConfirmRide = viewModel::confirmRide,
        onRepeat = viewModel::repeatGuidance,
        onEditFuture = { viewModel.openFutureEditor(availablePoints) }.takeIf { canEditLaterStops },
        onUseExternalMap = switchToMapApp,
        externalTrip = ExternalTripActions(
            onStep = { mode -> if (mode == cn.anitabi.navigator.navigation.HandoffMode.ARRIVE) arrival() else viewModel.handOff(mode) },
            onPause = viewModel::pauseExternalTrip,
            onResume = goOnInMapApp,
        ),
        onOpenBackgroundSettings = {
            onBackgroundTipDone()
            openBackgroundSettings(context)
            Unit
        }.takeIf { showBackgroundTip },
        onDismissBackgroundTip = onBackgroundTipDone,
    )
}

/** Only while this page is in front: one who is in another app, or on another page, sees no minutes. */
@Composable
private fun LooksUpBusArrivals(viewModel: NavigationViewModel) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, viewModel) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                viewModel.setBusArrivalVisible(true)
                awaitCancellation()
            } finally {
                viewModel.setBusArrivalVisible(false)
            }
        }
    }
}

/** Nobody can tap a dark screen awake at every corner. Only while turns are told: a ride or a stay can take an hour. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Map with one card on top and what to do next above it. [classify] tells in which region a place
 * lies, so that the times are those of the places. [background] draws behind both with the room
 * they take as padding; tests pass a plain box so no map is created.
 */
@Composable
internal fun NavigationScreen(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    modifier: Modifier = Modifier,
    settings: GuidanceSettings = GuidanceSettings(),
    classify: (GeoPoint) -> TerritoryRegion? = { null },
    liveBusArrival: LiveBusArrivalUi? = null,
    background: @Composable BoxScope.(NavigationKind, PaddingValues, GuidanceMapState) -> Unit = { _, _, _ -> },
) {
    val kind = navigationKind(plan, state)
    val detents = rememberCardDetents(plan.id)
    val map = rememberGuidanceMap(plan.id, kind, state.isInHand)
    ReturnToUser(map, hasUser = state.currentLocation != null)
    var bannerHeight by remember { mutableStateOf(0.dp) }
    val zone = remember(plan, headedForId(plan, state), activeLegIndex(plan, state), classify) { placeZone(plan, state, classify) }
    val clock = remember(zone) { PlaceClock(zone) }
    val shown = remember(plan, zone) { plan.withRideZones(zone) }
    val meantNow = actionsMeantNow(plan, state, actions)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = isSidePanel(maxWidth, maxHeight)
        val isInMapApp = plan.externalMap != null && !state.isTripOver
        val isLow = isTooLowForFooter(maxHeight, LocalDensity.current.fontScale, isInMapApp)
        val point = navigationPointSlots(plan, state.progress?.completedPointIds.orEmpty(), map)
        val moment = if (point != null) "point" else cardMoment(kind, state.isInHand, isLow)
        val detent = detents[moment] ?: if (point != null) PanelDetent.HALF else defaultDetent(kind, state.isInHand, isLow)
        val slots = point ?: navigationSlots(
            shown, state, meantNow, showTransit = hasTransitJourney(plan), clock, cardPlace(wide, maxHeight),
            lowHeight = maxHeight.takeIf { isLow },
            isBannerCovered = !wide && detent == PanelDetent.EXPANDED,
            liveBusArrival = liveBusArrival,
        )
        SheetScaffold(
            detent = detent,
            onDetentChange = {
                if (point != null && it == PanelDetent.COLLAPSED) map.selectedStops = emptyList()
                else detents[moment] = it
            },
            // Keep the map in view without hiding arrival controls or live bus times.
            mediumRatio = when {
                point != null -> SheetRatios.of("point")
                kind == NavigationKind.TRANSIT && state.isInHand && !isLow -> 0.52f
                else -> SheetRatios.of(kind.key)
            },
            wide = wide,
            layerKey = if (point != null) "point" else kind.key,
            layerDepth = if (point != null) 1 else 0,
            background = { insets -> background(kind, guidanceMapPadding(insets, bannerHeight), map) },
            overlay = { insets -> NavigationOverlay(shown, state, kind, map, settings, insets, wide) { bannerHeight = it } },
            message = { insets ->
                val top = if (bannerHeight > 0.dp && !insets.expanded) Modifier.padding(top = bannerHeight)
                    else Modifier.statusBarsPadding()
                NavigationJournalFeedback(Modifier.align(Alignment.TopCenter)
                    .padding(start = insets.start + Space.m, end = insets.end + Space.m, top = Space.s)
                    .then(top).widthIn(max = 480.dp))
            },
            header = slots.header,
            body = slots.body,
            footer = slots.footer,
        )
    }
}

/** The part of the map that something covers: the card, the banner, and on its side the bars of the phone. */
internal fun guidanceMapPadding(insets: SheetInsets, bannerHeight: Dp): PaddingValues =
    PaddingValues(start = insets.start, top = bannerHeight, end = insets.end, bottom = insets.settledBottom)

/**
 * Every tour that has a route shows it on the route map, with the card and the banner as padding
 * and the map following the user while guidance runs. A tour waiting for its route creates no
 * map at all; its card opens fully.
 */
@Composable
internal fun NavigationBackground(
    plan: TourPlan,
    state: NavigationRuntimeState,
    kind: NavigationKind,
    padding: PaddingValues,
    map: GuidanceMapState,
    isHeadingUp: Boolean,
) {
    when (kind) {
        NavigationKind.RECOVER -> Box(Modifier.fillMaxSize().background(LocalAppColors.current.surfaceMuted))
        NavigationKind.ROAD, NavigationKind.TRANSIT, NavigationKind.AT_STOP, NavigationKind.EXTERNAL -> {
            val completed = state.progress?.completedPointIds.orEmpty()
            val content = remember(plan, completed) { tripMapContent(plan, completed) }
            RouteMap(
                content = content,
                modifier = Modifier.fillMaxSize().then(map.creditAreas.mapOrigin),
                creditObstacles = map.creditAreas.onMap(),
                padding = padding,
                guidance = mapGuidance(plan, state, kind, map.view, isHeadingUp, map.overviewRequest, rememberNow(), map.controlInsets),
                onMovedByUser = map::movedByUser,
                onTouch = map::touched,
                onBearing = { map.bearing = it },
                onStopTap = { map.selectedStops = it },
                selectedStopId = map.selectedStops.firstOrNull(),
            )
        }
    }
}

/** How long the page waits for the trip that was under way when the app was closed. */
private const val TRIP_LOOKUP_MILLIS = 1_000L

/**
 * The page without a trip, and in [error] why there is none. Android may close the app behind this
 * page and open it here again. Its trip is looked for then, and until that is done nobody should read
 * that there is none.
 */
@Composable
internal fun MissingNavigationState(error: String?, onBack: () -> Unit) {
    val c = LocalAppColors.current
    var hasLooked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(TRIP_LOOKUP_MILLIS)
        hasLooked = true
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(c.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(Space.xxl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val message = error ?: NavigationCopy.NONE.takeIf { hasLooked } ?: return@Column
        Text(
            message,
            color = c.ink,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
        OutlineButton(CommonCopy.BACK, onClick = onBack, modifier = Modifier.padding(top = Space.l))
    }
}
