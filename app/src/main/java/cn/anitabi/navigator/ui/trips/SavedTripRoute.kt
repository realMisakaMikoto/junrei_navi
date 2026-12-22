package cn.anitabi.navigator.ui.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.model.shownMode
import cn.anitabi.navigator.data.repository.PlannerDraftState
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.firstStopNumber
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.navigation.TripStopList
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import kotlinx.coroutines.CancellationException

private const val SAVED_KIND = "saved"

/**
 * One saved trip: its stops on the map and one card with the order and progress. An
 * unfinished trip continues where it stopped, one not started is planned again in the same
 * order, and the places of one that is over can be walked again as a new trip. Routes are never
 * stored, so the map shows numbered stops only.
 * Planning takes the place of the places chosen at home, so while [placesAtStake] of those are
 * in no trip yet the user is asked first.
 * [map] draws the route map; tests pass an empty box so no map is created.
 */
@Composable
internal fun SavedTripRoute(
    repository: TourRepository,
    tourId: String,
    runningTourId: String? = null,
    placesAtStake: Int = 0,
    onBack: () -> Unit,
    onResume: (SavedTour) -> Unit,
    onReplan: (SavedTour) -> Unit,
    onAgain: (SavedTour) -> Unit = {},
    map: @Composable BoxScope.(RouteMapContent?, PaddingValues) -> Unit = { content, padding ->
        RouteMap(content, Modifier.fillMaxSize(), padding)
    },
) {
    var saved by remember(tourId) { mutableStateOf<SavedTour?>(null) }
    var loaded by remember(tourId) { mutableStateOf(false) }
    var failed by remember(tourId) { mutableStateOf(false) }
    LaunchedEffect(tourId) {
        try {
            saved = repository.get(tourId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            failed = true
        } finally {
            loaded = true
        }
    }
    BackHandler(onBack = onBack)
    var detent by rememberSaveable { mutableStateOf(PanelDetent.HALF) }
    var asking by remember(tourId) { mutableStateOf(false) }
    val tour = saved
    val plan: (SavedTour) -> Unit = { if (isTripOver(it.storedTour)) onAgain(it) else onReplan(it) }
    if (asking && tour != null) {
        ReplaceChosenPlaces(placesAtStake, onConfirm = { asking = false; plan(tour) }, onDismiss = { asking = false })
    }
    val content = remember(tour) { tour?.let { routeMapContent(it.plan, it.storedTour.completedPointIds) } }
    val c = LocalAppColors.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isSidePanel(maxWidth, maxHeight)
        SheetScaffold(
            detent = detent,
            onDetentChange = { detent = it },
            mediumRatio = SheetRatios.of(SAVED_KIND),
            wide = wide,
            layerKey = SAVED_KIND,
            background = { insets ->
                if (tour != null) map(content, insets.mapPadding) else Box(Modifier.fillMaxSize().background(c.surfaceMuted))
            },
            header = {
                SheetHeader(
                    title = tour?.let { it.storedTour.displayAnime.nameCn ?: it.storedTour.displayAnime.name } ?: TripsCopy.TITLE,
                    subtitle = tour?.let {
                        "${modeLabel(it.plan.shownMode)} · " +
                            TripsCopy.progress(it.storedTour.reachedCount(), it.storedTour.selectedPoints.size)
                    },
                    closeLabel = CommonCopy.BACK,
                    onClose = onBack,
                )
            },
            body = {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (tour == null) {
                        Text(
                            when {
                                !loaded -> CommonCopy.LOADING
                                failed -> SavedTripCopy.FAILED
                                else -> SavedTripCopy.GONE
                            },
                            color = c.inkMuted,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(vertical = Space.m).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    } else {
                        SavedTripBody(tour, runningTourId)
                    }
                }
            },
            footer = tour?.let {
                { SavedTripAction(it, runningTourId, onResume, onPlan = { if (placesAtStake > 0) asking = true else plan(it) }) }
            },
        )
    }
}

@Composable
private fun SavedTripBody(tour: SavedTour, runningTourId: String?) {
    if (tour.routeNeedsRefresh) Notice(SavedTripCopy.NEEDS_NETWORK)
    if (anotherTripRunning(tour, runningTourId)) Notice(SavedTripCopy.ANOTHER_RUNNING, warning = true)
    if (tour.routingError != null) Notice(SavedTripCopy.CANNOT_RESTORE, warning = true)
    SectionTitle(NavigationCopy.STOPS)
    TripStopList(
        points = tour.plan.orderedPoints,
        completedIds = tour.storedTour.completedPointIds,
        modifier = Modifier.padding(bottom = Space.m),
        firstNumber = firstStopNumber(tour.plan, tour.storedTour.completedPointIds),
    )
}

@Composable
private fun ReplaceChosenPlaces(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    InkDialog(
        onDismissRequest = onDismiss,
        title = { Text(SavedTripCopy.REPLACE_TITLE) },
        text = { Text(SavedTripCopy.replaceBody(count)) },
        confirmButton = { DialogAction(SavedTripCopy.REPLACE, onConfirm, warning = true) },
        dismissButton = { DialogAction(CommonCopy.CANCEL, onDismiss) },
    )
}

/** Places chosen at home that no saved trip has: gone for good once another trip's take their place. */
internal fun PlannerDraftState.placesNotYetInATrip(): Int =
    draft?.takeIf { it.generatedTourId == null && it.sourceTourId == null }?.selectedPoints?.size ?: 0

@Composable
private fun SavedTripAction(
    tour: SavedTour,
    runningTourId: String?,
    onResume: (SavedTour) -> Unit,
    onPlan: () -> Unit,
) {
    val canContinue = canContinueTrip(tour.storedTour)
    val canReplan = canReplanTrip(tour.storedTour)
    val continueEnabled = !anotherTripRunning(tour, runningTourId) && tour.routingError == null
    val planEnabled = runningTourId == null && tour.routingError == null
    when {
        canContinue && canReplan -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            OutlineButton(SavedTripCopy.REPLAN, onClick = onPlan, modifier = Modifier.weight(1f), enabled = planEnabled)
            InkButton(SavedTripCopy.CONTINUE, onClick = { onResume(tour) }, enabled = continueEnabled, modifier = Modifier.weight(1f))
        }
        canContinue -> InkButton(
            SavedTripCopy.CONTINUE,
            onClick = { onResume(tour) },
            enabled = continueEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
        else -> InkButton(
            if (isTripOver(tour.storedTour)) SavedTripCopy.AGAIN else SavedTripCopy.REPLAN,
            onClick = onPlan,
            enabled = planEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A trip under way goes on where it was. So does one stopped with "结束": it is saved as planned
 * but keeps the places already reached (the start does not count).
 */
internal fun canContinueTrip(tour: StoredTourV2): Boolean = when (tour.navigationState) {
    NavigationState.COMPLETED, NavigationState.ENDED -> false
    NavigationState.PLANNED -> tour.completedPointIds.any { it != tour.startPointId }
    else -> true
}

/** Anything not under way can be planned anew; a stopped trip too, since going on may not work. */
internal fun canReplanTrip(tour: StoredTourV2): Boolean = tour.navigationState == NavigationState.PLANNED || isTripOver(tour)

/** A trip that is over stays as the record it is: its places are walked again as a new trip. */
internal fun isTripOver(tour: StoredTourV2): Boolean =
    tour.navigationState == NavigationState.COMPLETED || tour.navigationState == NavigationState.ENDED

private fun anotherTripRunning(tour: SavedTour, runningTourId: String?): Boolean =
    runningTourId != null && runningTourId != tour.plan.id
