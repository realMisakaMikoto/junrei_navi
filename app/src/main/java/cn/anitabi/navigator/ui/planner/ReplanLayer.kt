package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Route
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.DraftCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.navigation.TripStopList
import cn.anitabi.navigator.ui.navigation.savedTripEnds

/**
 * A saved trip on its way to a new route. Its places and settings stay as they are, so the card
 * shows them as the trip's own page did, with how the search goes in place of its buttons.
 */
internal fun replanLayer(state: PlannerUiState, actions: PlannerActions): LayerSlots = LayerSlots(
    header = {
        SheetHeader(
            state.anime?.let { it.nameCn ?: it.name } ?: SavedTripCopy.REPLAN,
            subtitle = "${modeLabel(state.mode)} · ${CommonCopy.points(state.selectedPoints.size)}",
            closeLabel = CommonCopy.BACK,
            onClose = actions.onBack,
        )
    },
    body = {
        val scroll = rememberScrollState()
        ScrollToError(state) { scroll.animateScrollTo(0) }
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            PlannerRouteError(state, actions.onUseExternalMap, actions.onOpenSettings, Modifier.padding(vertical = Space.s))
            if (state.errorMessage == null) Notice(DraftCopy.SAVED_BODY)
            SectionTitle(NavigationCopy.STOPS)
            TripStopList(state.draftOrder, state.completedPointIds, state.savedTripEnds(), Modifier.padding(bottom = Space.m))
        }
    },
    footer = {
        if (state.isLoading) {
            PlanningInProgress(loadingRouteLabel(state), actions.onCancel)
        } else {
            InkButton(
                if (state.errorMessage != null) CommonCopy.RETRY else SavedTripCopy.REPLAN,
                actions.onGenerate,
                Modifier.fillMaxWidth(),
                enabled = state.canGenerate,
                icon = Icons.Rounded.Route,
            )
        }
    },
)

/** While a route is looked up: what is going on, and the way to stop it. */
@Composable
internal fun PlanningInProgress(label: String, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InkButton(
            label,
            onClick = {},
            enabled = false,
            icon = Icons.Rounded.Route,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        OutlineButton(CommonCopy.CANCEL, onCancel)
    }
}
