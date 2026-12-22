package cn.anitabi.navigator.ui.trips

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.data.repository.TripRecord
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.Space
import java.time.Duration
import java.time.Instant

/** How long a trip is offered on the first card after it was last touched; it stays in 我的行程 either way. */
private val OFFERED_FOR = Duration.ofDays(7)

/**
 * The trip to go on with: the one saved last, unless it is over. It was planned for later, or
 * stopped on the way with "结束". An older one is what the user has turned away from since.
 */
internal fun nextTrip(trips: List<TripRecord>, now: Instant): TripRecord? = trips
    .maxByOrNull { it.savedAtEpochMillis }
    ?.takeIf { !isTripOver(it.tour.storedTour) }
    ?.takeIf { Duration.between(Instant.ofEpochMilli(it.savedAtEpochMillis), now) < OFFERED_FOR }

internal fun nextTripStatus(trip: StoredTourV2): String =
    if (trip.isUnstarted) "${TripsCopy.READY} · ${CommonCopy.points(trip.selectedPoints.size)}"
    else "${TripsCopy.UNFINISHED} · ${tripStatus(trip)}"

/** Opens the page of [record], where it goes on or is planned again; nothing starts from here. */
@Composable
internal fun NextTripRow(record: TripRecord, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    RowGroup(modifier.padding(top = Space.xs, bottom = Space.xs)) {
        ListRow(
            title = record.tour.title,
            subtitle = nextTripStatus(record.tour.storedTour),
            onClick = onOpen,
            trailing = {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = LocalAppColors.current.inkFaint)
            },
        )
    }
}
