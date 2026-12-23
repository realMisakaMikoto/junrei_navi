package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.SettingRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** Fetches the places again and says how that went; the row itself is the way to try once more. */
@Composable
internal fun PlacesRow(places: DiscoveryState, onUpdate: () -> Unit) {
    val answer = rememberAnswerPause()
    val isUpdating = places.refreshing || answer.isHeldBack
    SettingRow(
        SettingsCopy.UPDATE_PLACES,
        onClick = {
            if (!isUpdating) {
                answer.holdBack()
                onUpdate()
            }
        },
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        value = if (isUpdating) SettingsCopy.PLACES_UPDATING else placesValue(places, System.currentTimeMillis(), ZoneId.systemDefault()),
    )
}

/** What the row says while nothing is being fetched; null before the stored places have been read. */
internal fun placesValue(places: DiscoveryState, nowMillis: Long, zone: ZoneId): String? = when {
    places.error == DiscoveryError.NETWORK -> SettingsCopy.PLACES_NO_NETWORK
    places.error == DiscoveryError.CACHE -> SettingsCopy.PLACES_NOT_KEPT
    places.error == DiscoveryError.INCOMPLETE -> SettingsCopy.PLACES_UNFINISHED
    places.error != null -> SettingsCopy.PLACES_FAILED
    places.snapshot == null -> null
    // A page is missing although nothing is wrong now, as after a network that came back too late for it.
    !places.detailsCurrent -> SettingsCopy.PLACES_UNFINISHED
    else -> SettingsCopy.placesCurrent(dayAndTime(places.snapshot.checkedAtMillis, nowMillis, zone))
}

private fun dayAndTime(atMillis: Long, nowMillis: Long, zone: ZoneId): String {
    val at = Instant.ofEpochMilli(atMillis).atZone(zone)
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    return "${CommonCopy.day(at.toLocalDate(), today)} ${at.format(CLOCK)}"
}
