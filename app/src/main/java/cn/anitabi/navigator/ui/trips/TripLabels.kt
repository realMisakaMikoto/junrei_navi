package cn.anitabi.navigator.ui.trips

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.model.shownMode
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
    return when {
        trip.navigationState == NavigationState.COMPLETED -> TripsCopy.FINISHED
        trip.navigationState == NavigationState.ENDED -> if (reached == 0) TripsCopy.ENDED else "${TripsCopy.ENDED} · $progress"
        trip.isUnstarted -> TripsCopy.READY
        else -> progress
    }
}

/** What tells two trips to the same work apart: the day they were last saved, the way, the size and how far they got. */
internal fun tripSummary(record: TripRecord, today: LocalDate, zone: ZoneId): String = listOf(
    CommonCopy.day(Instant.ofEpochMilli(record.savedAtEpochMillis).atZone(zone).toLocalDate(), today),
    modeLabel(record.tour.plan.shownMode),
    CommonCopy.points(record.tour.storedTour.selectedPoints.size),
    tripStatus(record.tour.storedTour),
).joinToString(" · ")

internal val SavedTour.title: String
    get() = storedTour.displayAnime.let { it.nameCn ?: it.name }
