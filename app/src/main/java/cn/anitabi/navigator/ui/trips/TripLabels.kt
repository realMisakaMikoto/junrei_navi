package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.model.shownMode
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TripRecord
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.home.layers.modeLabel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** How far a trip got, in the words its row in the list and its own page share. */
internal fun tripStatus(trip: StoredTourV2): String {
    val reached = trip.reachedCount()
    val progress = TripsCopy.progress(reached, trip.selectedPoints.size)
    val state = trip.standing().state
    return when {
        state == NavigationState.COMPLETED -> TripsCopy.FINISHED
        state == NavigationState.ENDED -> if (reached == 0) TripsCopy.ENDED else "${TripsCopy.ENDED} · $progress"
        trip.isUnstarted -> TripsCopy.READY
        else -> progress
    }
}

/** A trip that is over stays as the record it is: its places are walked again as a new trip. */
internal fun isTripOver(trip: StoredTourV2): Boolean = trip.standing().isOver

/**
 * Where the trip stands. Older versions kept a trip that was stopped at its last place as one to go
 * on with, though it leads nowhere any more. So a stopped trip is judged by the rule it would be
 * stored by today.
 */
private fun StoredTourV2.standing(): NavigationProgress {
    val isStopped = navigationState == NavigationState.PLANNED && !isUnstarted
    return toNavigationProgress().let { if (isStopped) toUnresolvedPlan().stoppedAt(it) else it }
}

/** What tells two trips to the same work apart: the day they were last saved, the way, the size and how far they got. */
internal fun tripSummary(record: TripRecord, today: LocalDate, zone: ZoneId): String = listOf(
    CommonCopy.day(Instant.ofEpochMilli(record.savedAtEpochMillis).atZone(zone).toLocalDate(), today),
    modeLabel(record.tour.plan.shownMode),
    CommonCopy.points(record.tour.storedTour.selectedPoints.size),
    tripStatus(record.tour.storedTour),
).joinToString(" · ")

internal val SavedTour.title: String
    get() = storedTour.schedule?.title?.takeIf(String::isNotBlank)
        ?: storedTour.selectedAnimes.filter { it.subjectId > 0 }.takeIf { list ->
            list.isNotEmpty() && storedTour.selectedAnimes.any { it.subjectId < 0 }
        }?.let { works ->
            val first = works.first().let { it.nameCn ?: it.name }
            if (works.size == 1) first else "《$first》等 ${works.size} 部作品"
        } ?: storedTour.displayAnime.let { it.nameCn ?: it.name }
