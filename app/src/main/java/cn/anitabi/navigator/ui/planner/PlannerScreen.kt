package cn.anitabi.navigator.ui.planner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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


/** The preview lies above the settings and their option layers, so reaching it moves forward. */
private const val PREVIEW_DEPTH = 2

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
internal class PlannerActions(
    val onBack: () -> Unit = {},
    val onModeChange: (TravelMode) -> Unit = {},
    val onObjectiveChange: (RouteObjective) -> Unit = {},
    /** Ends anywhere or where the trip begins; [onFixedEndChange] names a place to end at. */
    val onEndPolicyChange: (EndPolicy) -> Unit = {},
    val onStartChange: (String) -> Unit = {},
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
)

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
    val detents = remember { mutableStateMapOf<String, PanelDetent>() }
    val settingsScroll = rememberScrollState()
    val settingsPlace = remember(settingsScroll) { SettingsPlace(settingsScroll) }
    val plan = state.plan
    val isReplan = plan == null && state.isSavedTrip
    val kind = when {
        plan != null -> "planner:preview"
        isReplan -> "planner:replan"
        else -> layer.kind
    }
    val layerKey = when {
        plan != null -> "preview"
        isReplan -> "replan"
        else -> layer.name
    }
    val detent = detents[layerKey] ?: PanelDetent.HALF
    val toSettings = { layer = PlannerLayer.SETTINGS }

    BackHandler(enabled = plan != null, onBack = actions.onCloseRoute)
    BackHandler(enabled = plan == null && !isReplan && layer != PlannerLayer.SETTINGS, onBack = toSettings)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = isSidePanel(maxWidth, maxHeight)
        val slots = when {
            plan != null -> previewLayer(state, plan, actions)
            isReplan -> replanLayer(state, actions)
            else -> settingsLayers(state.withinTransitLimits(), layer, actions, settingsPlace, open = { layer = it }, back = toSettings)
        }
        SheetScaffold(
            detent = detent,
            onDetentChange = { detents[layerKey] = it },
            mediumRatio = SheetRatios.of(kind),
            wide = wide,
            layerKey = layerKey,
            layerDepth = when {
                plan != null -> PREVIEW_DEPTH
                isReplan || layer == PlannerLayer.SETTINGS -> 0
                else -> 1
            },
            background = { insets -> mapContent(insets.mapPadding) },
            header = slots.header,
            body = slots.body,
            footer = slots.footer,
        )
    }
}
