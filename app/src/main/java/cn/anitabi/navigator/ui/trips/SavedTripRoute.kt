package cn.anitabi.navigator.ui.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.core.model.shownMode
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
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
import cn.anitabi.navigator.ui.navigation.ends
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel
import kotlinx.coroutines.CancellationException

private const val SAVED_KIND = "saved"

/**
 * What the page of a saved trip can do. [onResume] goes on with the trip, or begins one that was
 * never started; [onDelete] answers whether the trip is gone.
 */
internal class SavedTripActions(
    val onBack: () -> Unit,
    val onResume: (SavedTour) -> Unit = {},
    val onReplan: (SavedTour) -> Unit = {},
    val onAgain: (SavedTour) -> Unit = {},
    val onDelete: suspend (SavedTour) -> Boolean = { false },
    val onOpenSettings: () -> Unit = {},
)

/**
 * One saved trip: its stops on the map and one card with the order and progress. An
 * unfinished trip continues where it stopped, one not started is planned again in the same
 * order, and the places of one that is over can be walked again as a new trip. Routes are never
 * stored: only while the app still has one in memory is it drawn, and can the trip begin at once.
 * Planning takes the place of the places chosen at home, so while that would lose some of them
 * ([placesAtStake]) the user is asked first. [refusal] says why going on did not start,
 * [planFailure] why planning did not.
 * [map] draws the route map; tests pass an empty box so no map is created.
 */
@Composable
internal fun SavedTripRoute(
    repository: TourRepository,
    tourId: String,
    actions: SavedTripActions,
    runningTourId: String? = null,
    placesAtStake: (SavedTour) -> Int = { 0 },
    refusal: String? = null,
    planFailure: String? = null,
    map: @Composable BoxScope.(RouteMapContent?, PaddingValues) -> Unit = { content, padding ->
        RouteMap(content, Modifier.fillMaxSize(), padding)
    },
) {
    val page = rememberTripOnPage(repository, tourId)
    val tour = (page as? TripOnPage.Shown)?.trip
    BackHandler(onBack = actions.onBack)
    var detent by rememberSaveable { mutableStateOf(PanelDetent.HALF) }
    var isDeleteFailed by remember(tourId) { mutableStateOf(false) }
    val content = remember(tour) { tour?.let { routeMapContent(it.plan, it.storedTour.completedPointIds) } }
    val c = LocalAppColors.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        SheetScaffold(
            detent = detent,
            onDetentChange = { detent = it },
            mediumRatio = SheetRatios.of(SAVED_KIND),
            wide = isSidePanel(maxWidth, maxHeight),
            layerKey = SAVED_KIND,
            background = { insets ->
                if (tour != null) map(content, insets.mapPadding) else Box(Modifier.fillMaxSize().background(c.surfaceMuted))
            },
            header = {
                SheetHeader(
                    title = tour?.title ?: TripsCopy.TITLE,
                    subtitle = tour?.let { "${modeLabel(it.plan.shownMode)} · ${tripStatus(it.storedTour)}" },
                    closeLabel = CommonCopy.BACK,
                    onClose = actions.onBack,
                    actions = {
                        if (tour != null && tour.storedTour.id != runningTourId) DeleteTripAction(
                            onDelete = { actions.onDelete(tour) },
                            onDeleted = actions.onBack,
                            onFailed = { isDeleteFailed = true },
                        )
                    },
                )
            },
            body = {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (isDeleteFailed) Notice(SavedTripCopy.DELETE_FAILED, warning = true)
                    if (tour == null) TripMissing(page) else SavedTripBody(tour)
                }
            },
            footer = tour?.let { { SavedTripFooter(it, runningTourId, placesAtStake(it), refusal, planFailure, actions) } },
        )
    }
}

private sealed interface TripOnPage {
    data object Loading : TripOnPage
    data object Gone : TripOnPage
    data object Unreadable : TripOnPage
    data class Shown(val trip: SavedTour) : TripOnPage
}

/** The trip as it is saved now. It is read again after every change, and stays on the page until that is done. */
@Composable
private fun rememberTripOnPage(repository: TourRepository, tourId: String): TripOnPage {
    val changes by repository.persistedChanges.collectAsStateWithLifecycle()
    val page by produceState<TripOnPage>(TripOnPage.Loading, repository, tourId, changes) {
        val read = readTrip(repository, tourId)
        // A trip deleted here stays until the page has closed: it is on its way out already.
        if (read != TripOnPage.Gone || value !is TripOnPage.Shown) value = read
    }
    return page
}

private suspend fun readTrip(repository: TourRepository, tourId: String): TripOnPage = try {
    repository.get(tourId)?.let { TripOnPage.Shown(it) } ?: TripOnPage.Gone
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    TripOnPage.Unreadable
}

@Composable
private fun TripMissing(page: TripOnPage) = Text(
    when (page) {
        TripOnPage.Unreadable -> SavedTripCopy.FAILED
        TripOnPage.Gone -> SavedTripCopy.GONE
        else -> CommonCopy.LOADING
    },
    color = LocalAppColors.current.inkMuted,
    style = MaterialTheme.typography.bodyLarge,
    modifier = Modifier.padding(vertical = Space.m).semantics { liveRegion = LiveRegionMode.Polite },
)

@Composable
private fun SavedTripBody(tour: SavedTour) {
    if (tour.routeNeedsRefresh && canContinueTrip(tour.storedTour)) Notice(SavedTripCopy.NEEDS_NETWORK)
    SectionTitle(NavigationCopy.STOPS)
    TripStopList(
        points = tour.plan.placesInOrder(tour.storedTour.completedPointIds),
        completedIds = tour.storedTour.completedPointIds,
        ends = tour.storedTour.ends(),
        modifier = Modifier.padding(bottom = Space.m),
    )
}
