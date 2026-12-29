package cn.anitabi.navigator.ui.trips

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.data.repository.PlannerDraftState
import cn.anitabi.navigator.data.repository.SavedTour
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.journal.differsFrom
import cn.anitabi.navigator.data.journal.forRepeat
import cn.anitabi.navigator.data.journal.returnElapsed
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.copy.SavedTripCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.ButtonRow
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.NoticeAction
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.navigation.rememberNow
import cn.anitabi.navigator.ui.planner.missedRide
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The buttons for a saved trip, and right above them why one of them does nothing. [isAsking] says that
 * the question about the places chosen at home is open, which [onAsk] opens and closes.
 */
@Composable
internal fun SavedTripFooter(
    tour: SavedTour,
    runningTourId: String?,
    placesAtStake: Int,
    refusal: String?,
    planFailure: String?,
    actions: SavedTripActions,
    isAsking: Boolean,
    onAsk: (Boolean) -> Unit,
) {
    val book = LocalBook.current
    val journal = book?.store?.state?.collectAsStateWithLifecycle()?.value
    val day = tour.plan.schedule?.dayId?.let { journal?.day(it) }
    val completed = tour.storedTour.completedPointIds
    val changed = day?.differsFrom(tour.plan, completed) == true
    val resumeDay = day?.takeIf { runningTourId == null && (changed || it.finished > 0) }
    val repeat = {
        if (book != null && tour.plan.schedule != null) book.open(Page.Repeat(tour.plan.forRepeat(completed)))
        else actions.onAgain(tour)
    }
    val plan = {
        if (resumeDay != null && book != null) book.plan(resumeDay, tour.title)
        else if (isTripOver(tour.storedTour)) repeat() else actions.onReplan(tour)
    }
    if (isAsking && placesAtStake > 0) {
        ReplaceChosenPlaces(placesAtStake, onConfirm = { onAsk(false); plan() }, onDismiss = { onAsk(false) })
    }
    Column(Modifier.fillMaxWidth()) {
        if (anotherTripRunning(tour, runningTourId)) Notice(SavedTripCopy.ANOTHER_RUNNING, warning = true)
        if (tour.routingError != null) Notice(SavedTripCopy.CANNOT_RESTORE, warning = true)
        if (refusal != null) {
            NoticeAction(refusal, SettingsCopy.OPEN_SYSTEM_SETTINGS, actions.onOpenSettings, Modifier.comingIntoSight(), warning = true)
        }
        if (planFailure != null) {
            Notice(planFailure, Modifier.comingIntoSight().semantics { liveRegion = LiveRegionMode.Assertive }, warning = true)
        }
        val request = { if (placesAtStake > 0) onAsk(true) else plan() }
        if (resumeDay != null && book != null) {
            val next = resumeDay.next.firstOrNull()
            val ready = hasSettledOn(resumeDay.id to next?.id, comesWithPage = true)
            val label = next?.let { "续走剩余 ${resumeDay.next.size} 站" } ?: "规划返程"
            val resume = {
                if (ready) {
                    val now = Instant.now()
                    if (!changed && tour.routingError == null && canContinueTrip(tour.storedTour) &&
                        !resumeDay.returnElapsed(now)) actions.onResume(tour)
                    else request()
                }
            }
            TextAction(if (next == null) "手账已无待访机位 · 查看当天" else "手账下一站 · ${next.scene.name}", {
                book.openDay(resumeDay.id)
            }, Modifier.fillMaxWidth())
            ButtonRow {
                OutlineButton("重走全程", { if (ready) repeat() })
                if (next != null || resumeDay.station != null) InkButton(label, resume)
            }
        } else SavedTripButtons(tour, runningTourId, actions.onResume, onPlan = request)
    }
}

@Composable
private fun SavedTripButtons(tour: SavedTour, runningTourId: String?, onResume: (SavedTour) -> Unit, onPlan: () -> Unit) {
    val canGo = canGo(tour, rememberNow(LocalWindowInfo.current.isWindowFocused))
    val canReplan = canReplanTrip(tour.storedTour)
    // The row that opened this page may have been tapped twice, and the second tap would set out.
    val isMeant = hasSettledOn(canGo to canReplan, comesWithPage = true)
    val go = { if (isMeant) onResume(tour) }
    val plan = { if (isMeant) onPlan() }
    val goLabel = if (tour.storedTour.isUnstarted) PreviewCopy.START else SavedTripCopy.CONTINUE
    val goEnabled = !anotherTripRunning(tour, runningTourId) && tour.routingError == null
    val planEnabled = runningTourId == null && tour.routingError == null
    when {
        canGo && canReplan -> ButtonRow {
            OutlineButton(SavedTripCopy.REPLAN, onClick = plan, enabled = planEnabled)
            InkButton(goLabel, onClick = go, enabled = goEnabled)
        }
        canGo -> InkButton(goLabel, onClick = go, enabled = goEnabled, modifier = Modifier.fillMaxWidth())
        else -> InkButton(
            if (isTripOver(tour.storedTour)) SavedTripCopy.AGAIN else SavedTripCopy.REPLAN,
            onClick = plan,
            enabled = planEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ReplaceChosenPlaces(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) = InkDialog(
    onDismissRequest = onDismiss,
    title = { Text(SavedTripCopy.REPLACE_TITLE) },
    text = { Text(SavedTripCopy.replaceBody(count)) },
    confirmButton = { DialogAction(SavedTripCopy.REPLACE, onConfirm, warning = true) },
    dismissButton = { DialogAction(CommonCopy.CANCEL, onDismiss) },
)

/**
 * Asks once, for as long as [isAsking] says, and then deletes. Nothing brings a deleted trip back, so
 * [onFailed] keeps the page open.
 */
@Composable
internal fun DeleteTripAction(
    isAsking: Boolean,
    onAsk: (Boolean) -> Unit,
    onDelete: suspend () -> Boolean,
    onDeleted: () -> Unit,
    onFailed: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var isDeleting by remember { mutableStateOf(false) }
    val delete: () -> Unit = {
        onAsk(false)
        isDeleting = true
        scope.launch {
            val isGone = try {
                onDelete()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            isDeleting = false
            if (isGone) onDeleted() else onFailed()
        }
    }
    TextAction(CommonCopy.DELETE, { onAsk(true) }, Modifier.testTag(TestTags.TRIP_DELETE), enabled = !isDeleting)
    if (isAsking) InkDialog(
        onDismissRequest = { onAsk(false) },
        title = { Text(SavedTripCopy.DELETE_TITLE) },
        text = { Text(SavedTripCopy.DELETE_BODY) },
        confirmButton = { DialogAction(CommonCopy.DELETE, delete, warning = true) },
        dismissButton = { DialogAction(CommonCopy.CANCEL, { onAsk(false) }) },
    )
}

/** Places chosen at home that no saved trip has: gone for good once another trip's take their place. */
internal fun PlannerDraftState.placesNotYetInATrip(): Int =
    draft?.takeIf { it.generatedTourId == null && it.sourceTourId == null }?.selectedPoints?.size ?: 0

/** How many chosen places planning [trip] anew would take away. None while the trip has them all itself. */
internal fun PlannerDraftState.placesLostTo(trip: SavedTour): Int {
    val inTrip = trip.storedTour.selectedPoints.mapTo(HashSet(), PilgrimagePoint::id)
    return if (draft?.selectedPoints.orEmpty().all { it.id in inTrip }) 0 else placesNotYetInATrip()
}

/**
 * A trip under way goes on where it was. So does one stopped with "结束": it is saved as planned
 * but keeps the places already reached (the start does not count).
 */
internal fun canContinueTrip(tour: StoredTourV2): Boolean = !tour.isUnstarted && !isTripOver(tour)

/**
 * A trip never started begins at once while its route is still in memory. Once its first ride has
 * left, another route is needed.
 */
internal fun canStartTrip(tour: SavedTour, now: Instant): Boolean =
    tour.storedTour.isUnstarted && !tour.routeNeedsRefresh && tour.plan.missedRide(now) == null

/** Whether the trip can go on or begin as it is saved, without another route. */
internal fun canGo(tour: SavedTour, now: Instant): Boolean = canContinueTrip(tour.storedTour) || canStartTrip(tour, now)

/** Anything not under way can be planned anew; a stopped trip too, since going on may not work. */
internal fun canReplanTrip(tour: StoredTourV2): Boolean = tour.navigationState == NavigationState.PLANNED || isTripOver(tour)

private fun anotherTripRunning(tour: SavedTour, runningTourId: String?): Boolean =
    runningTourId != null && runningTourId != tour.plan.id
