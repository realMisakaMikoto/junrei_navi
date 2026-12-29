package cn.anitabi.navigator.ui.planner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import java.time.LocalDate
import java.time.LocalTime

/** Card layers of the planner before a route exists. The route preview replaces them once a plan exists. */
internal enum class PlannerLayer(val kind: String) {
    SETTINGS("planner:settings"),
    START("planner:option"),
    END("planner:option"),
    ORDER("planner:option"),
    STAY("planner:option"),
    TIME("planner:option"),
    PREFS("planner:option"),
}

/** Everything the planner screen can ask for. Defaults do nothing, so tests pass only what they check. */
internal data class PlannerActions(
    val onBack: () -> Unit = {},
    val onModeChange: (TravelMode) -> Unit = {},
    val onObjectiveChange: (RouteObjective) -> Unit = {},
    /** Ends anywhere or where the trip begins; [onFixedEndChange] names a place to end at. */
    val onEndPolicyChange: (EndPolicy) -> Unit = {},
    val onStartChange: (String) -> Unit = {},
    val onManualOrigin: (cn.anitabi.navigator.core.model.PilgrimagePoint) -> Unit = {},
    val onUseCurrentLocation: () -> Unit = {},
    val onFixedEndChange: (String) -> Unit = {},
    val onAutomaticOrder: () -> Unit = {},
    val onTransitScheduleChange: (TransitTimeMode, LocalDate, LocalTime) -> Unit = { _, _, _ -> },
    val onTransitPreferenceChange: (TransitRoutingPreference) -> Unit = {},
    val onTransitTravelModeToggle: (TransitTravelMode) -> Unit = {},
    val onDwellChange: (String) -> Unit = {},
    val onGenerate: () -> Unit = {},
    /** Plans the route on screen once more, after its first ride has left. */
    val onGenerateAgain: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onUseExternalMap: () -> Unit = {},
    val onOpenSettings: (PlannerProblem) -> Unit = {},
    /** Leaves the route preview; the planner clears the route, a reopened saved trip closes. */
    val onCloseRoute: () -> Unit = {},
    val onMove: (Int, Int) -> Unit = { _, _ -> },
    val onApplyOrder: () -> Unit = {},
    val onStartNavigation: () -> Unit = {},
) {
    /** The same without everything the button at the foot of the card can stand for. */
    fun withoutSteps() = copy(onGenerate = {}, onGenerateAgain = {}, onCancel = {}, onApplyOrder = {}, onStartNavigation = {})
}

/**
 * Route map with one card on top, like the home screen. Before a route exists the card
 * holds the settings and its option layers, or the saved trip a new route is looked up for;
 * afterwards it holds the route preview.
 * [mapContent] draws the map with the card's settled padding; tests pass a plain box.
 */
@Composable
internal fun PlannerScreen(
    state: PlannerUiState,
    actions: PlannerActions,
    modifier: Modifier = Modifier,
    mapContent: @Composable BoxScope.(PaddingValues) -> Unit = {},
) {
    var layer by rememberSaveable { mutableStateOf(PlannerLayer.SETTINGS) }
    var askedTime by rememberSaveable { mutableStateOf<TransitTimeMode?>(null) }
    var detents by rememberSaveable { mutableStateOf(emptyMap<String, PanelDetent>()) }
    val settingsScroll = rememberScrollState()
    val settingsPlace = remember(settingsScroll) { SettingsPlace(settingsScroll) }
    val plan = state.plan
    val page = cardPage(state, layer)
    val shown = state.withinTransitLimits()
    val meantNow = actionsMeantNow(state, actions)
    val toSettings = { layer = PlannerLayer.SETTINGS }

    // An option may have been opened while the route was looked up. Closing the route leads past it.
    LaunchedEffect(plan != null) { if (plan != null) toSettings() }
    BackHandler(enabled = plan != null, onBack = actions.onCloseRoute)
    BackHandler(enabled = page.isOption, onBack = toSettings)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val slots = when {
            plan != null -> previewLayer(state, plan, meantNow)
            state.isSavedTrip -> replanLayer(state, meantNow)
            else -> settingsLayers(shown, layer, meantNow, settingsPlace, { layer = it }, askTime = { askedTime = it }, back = toSettings)
        }
        SheetScaffold(
            detent = detents[page.key] ?: PanelDetent.HALF,
            onDetentChange = { detents = detents + (page.key to it) },
            mediumRatio = SheetRatios.of(page.kind),
            wide = isSidePanel(maxWidth, maxHeight),
            layerKey = page.key,
            layerDepth = page.depth,
            background = { insets -> mapContent(insets.mapPadding) },
            header = slots.header,
            body = slots.body,
            footer = slots.footer,
        )
    }
    // After the app was ended the settings are read again, and until then this is no trip by public transport.
    val mode = askedTime.takeIf { state.mode == TravelMode.TRANSIT } ?: return
    TimeQuestion(shown, mode, onDismiss = { askedTime = null }) { day, time ->
        askedTime = null
        actions.onTransitScheduleChange(mode, day, time)
        toSettings()
    }
}

/** What the card shows, how far it opens for it, and how deep that lies: a deeper page comes in from below. */
private data class CardPage(val key: String, val kind: String, val depth: Int, val isOption: Boolean = false)

private fun cardPage(state: PlannerUiState, layer: PlannerLayer): CardPage = when {
    state.plan != null -> CardPage("preview", "planner:preview", depth = 2)
    state.isSavedTrip -> CardPage("replan", "planner:replan", depth = 0)
    layer == PlannerLayer.SETTINGS -> CardPage(layer.name, layer.kind, depth = 0)
    else -> CardPage(layer.name, layer.kind, depth = 1, isOption = true)
}
