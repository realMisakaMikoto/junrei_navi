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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isExternalMapNavigation
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.NavigationViewModel
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.map.NavigationMapView
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.settings.openBackgroundSettings
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold

private val WIDE_MIN_WIDTH = 840.dp

@Composable
fun NavigationRoute(
    viewModel: NavigationViewModel,
    availablePoints: List<PilgrimagePoint>,
    onBack: (String?) -> Unit,
    showBackgroundTip: Boolean = false,
    onBackgroundTipDone: () -> Unit = {},
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editState by viewModel.editState.collectAsStateWithLifecycle()
    val plan = state.plan
    BackHandler { onBack(plan?.id) }

    if (plan == null) {
        MissingNavigationState(state.errorMessage ?: NavigationCopy.NONE, onBack = { onBack(null) })
        return
    }
    val external = plan.executionStrategy.isExternalMapNavigation()
    val actions = NavigationActions(
        onBack = { onBack(plan.id) },
        onStop = {
            viewModel.stop()
            if (!external) onBack(plan.id)
        },
        onArrived = viewModel::markArrived,
        onRefreshTransit = viewModel::refreshTransit,
        onOpenExternalLeg = viewModel::openCurrentExternalLeg,
        onStartNextExternalLeg = viewModel::startNextExternalLeg,
        onPauseExternal = viewModel::pauseExternal,
        onResumeExternal = viewModel::resumeExternal,
        onEditFuture = { viewModel.openFutureEditor(availablePoints) },
        onOpenBackgroundSettings = {
            onBackgroundTipDone()
            openBackgroundSettings(context)
            Unit
        }.takeIf { showBackgroundTip },
        onDismissBackgroundTip = onBackgroundTipDone,
    )
    NavigationScreen(plan, state, actions) { kind, padding -> NavigationBackground(plan, state, kind, padding) }

    if (editState.isOpen) {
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

/**
 * Map with one card on top. [background] draws behind the card with the card's settled
 * padding; tests pass a plain box so no map is created.
 */
@Composable
internal fun NavigationScreen(
    plan: TourPlan,
    state: NavigationRuntimeState,
    actions: NavigationActions,
    modifier: Modifier = Modifier,
    background: @Composable BoxScope.(NavigationKind, PaddingValues) -> Unit = { _, _ -> },
) {
    val kind = navigationKind(plan, state)
    val detents = remember(plan.id) { mutableStateMapOf<NavigationKind, PanelDetent>() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= WIDE_MIN_WIDTH || maxWidth > maxHeight
        val slots = navigationSlots(plan, state, actions, showTransit = hasTransitJourney(plan))
        SheetScaffold(
            detent = detents[kind] ?: kind.defaultDetent,
            onDetentChange = { detents[kind] = it },
            mediumRatio = SheetRatios.of(kind.key),
            wide = wide,
            layerKey = kind.key,
            background = { insets -> background(kind, insets.mapPadding) },
            header = slots.header,
            body = slots.body,
            footer = slots.footer,
        )
    }
}

/**
 * Road guidance is drawn by Google inside its own view, so that view is laid out above the
 * card rather than under it: its header, footer and logo stay uncovered. Transit and external
 * tours show the route map with the card as padding. A tour waiting for its route creates no
 * map at all; its card opens fully.
 */
@Composable
private fun NavigationBackground(plan: TourPlan, state: NavigationRuntimeState, kind: NavigationKind, padding: PaddingValues) {
    when (kind) {
        NavigationKind.ROAD -> NavigationMapView(
            onMapReady = { map -> map.uiSettings.isMapToolbarEnabled = false },
            navigationUiEnabled = true,
            // Google's guidance header must not sit under the status bar.
            modifier = Modifier.fillMaxSize().padding(padding).statusBarsPadding(),
        )
        NavigationKind.RECOVER -> Box(Modifier.fillMaxSize().background(LocalAppColors.current.surfaceMuted))
        NavigationKind.TRANSIT, NavigationKind.EXTERNAL -> {
            val content = remember(plan) { routeMapContent(plan) }
            RouteMap(
                content = content,
                modifier = Modifier.fillMaxSize(),
                padding = padding,
                currentLocation = state.currentLocation,
                followCurrentLocation = state.isRunning,
            )
        }
    }
}

@Composable
private fun MissingNavigationState(message: String, onBack: () -> Unit) {
    val c = LocalAppColors.current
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
        Text(
            message,
            color = c.ink,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
        OutlineButton(CommonCopy.BACK, onClick = onBack, modifier = Modifier.padding(top = Space.l))
    }
}
