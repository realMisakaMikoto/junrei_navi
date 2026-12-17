package cn.anitabi.navigator.ui.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.shownMode
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.RouteMapContent
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.navigation.TripStopList
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import kotlinx.coroutines.CancellationException

private val WIDE_MIN_WIDTH = 840.dp
private const val SAVED_KIND = "saved"
private val IN_PROGRESS_EXCLUDED = setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED)

/**
 * One saved trip: its stops on the map and one card with the order and progress. An
 * unfinished trip continues where it stopped; a finished or unstarted one is planned again
 * in the same order. Routes are never stored, so the map shows numbered stops only.
 * [map] draws the route map; tests pass an empty box so no map is created.
 */
@Composable
internal fun SavedTripRoute(
    repository: TourRepository,
    tourId: String,
    runningTourId: String? = null,
    onBack: () -> Unit,
    onResume: (SavedTour) -> Unit,
    onReplan: (SavedTour) -> Unit,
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
    val tour = saved
    val content = remember(tour) { tour?.plan?.let(::routeMapContent) }
    val c = LocalAppColors.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= WIDE_MIN_WIDTH || maxWidth > maxHeight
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
                            TripsCopy.progress(it.storedTour.completedPointIds.size, it.storedTour.selectedPoints.size)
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
            footer = tour?.let { { SavedTripAction(it, runningTourId, onResume, onReplan) } },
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
    )
}

@Composable
private fun SavedTripAction(
    tour: SavedTour,
    runningTourId: String?,
    onResume: (SavedTour) -> Unit,
    onReplan: (SavedTour) -> Unit,
) {
    if (tour.storedTour.navigationState !in IN_PROGRESS_EXCLUDED) {
        InkButton(
            SavedTripCopy.CONTINUE,
            onClick = { onResume(tour) },
            enabled = !anotherTripRunning(tour, runningTourId) && tour.routingError == null,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        InkButton(
            SavedTripCopy.REPLAN,
            onClick = { onReplan(tour) },
            enabled = runningTourId == null && tour.plan.selectedPoints.size >= 2 && tour.routingError == null,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun anotherTripRunning(tour: SavedTour, runningTourId: String?): Boolean =
    runningTourId != null && runningTourId != tour.plan.id
