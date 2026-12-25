package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.region.localZone
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.NavigationCopy
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

/**
 * The clock the places of a trip go by. Timetables use it, so the times the app works out itself
 * do too: a phone that still keeps the time of home would put two clocks on one screen. Without a
 * [zone] nobody knows better than the phone. The phone's own zone is read anew every time, since
 * it changes on the way when the user crosses into another one.
 */
internal class PlaceClock(private val zone: ZoneId? = null, private val phoneZone: () -> ZoneId = ZoneId::systemDefault) {
    fun timeAt(moment: Instant): ZonedDateTime = moment.atZone(zone ?: phoneZone())

    /** True while the phone shows another time than the places do. */
    fun isElsewhere(moment: Instant): Boolean =
        zone != null && zone.rules.getOffset(moment) != phoneZone().rules.getOffset(moment)

    /** [time] with a word for whose time it is, where the phone shows another. */
    fun named(time: String, now: Instant): String = if (isElsewhere(now)) NavigationCopy.localTime(time) else time
}

/**
 * The zone of the place headed for, by the region it lies in. Where the regions do not tell, the
 * next ride does, by the zone of its stations or the offset its times are given in.
 */
internal fun placeZone(plan: TourPlan, state: NavigationRuntimeState, classify: (GeoPoint) -> TerritoryRegion?): ZoneId? {
    val placeId = headedForId(plan, state)
    val place = plan.selectedPoints.firstOrNull { it.id == placeId }?.coordinate ?: plan.legs.lastOrNull()?.to
    val rides = plan.legs.drop(activeLegIndex(plan, state).coerceAtLeast(0)) + plan.legs
    return place?.let(classify)?.localZone() ?: rides.firstNotNullOfOrNull { it.transit?.ownZone() }
}

/** The clock the rides of this trip go by, whichever of them tells it first. */
internal fun TourPlan.rideClock(phoneZone: () -> ZoneId = ZoneId::systemDefault): PlaceClock =
    PlaceClock(legs.firstNotNullOfOrNull { it.transit?.ownZone() }, phoneZone)

private fun TransitLegDetails.ownZone(): ZoneId? =
    listOfNotNull(arrivalTimeZone, departureTimeZone).firstNotNullOfOrNull { runCatching { ZoneId.of(it) }.getOrNull() }
        ?: listOfNotNull(arrivalTime, departureTime).firstNotNullOfOrNull(::offsetOrNull)

/** Services that name no zone give the time in UTC, which says nothing about the place. */
private fun offsetOrNull(time: String): ZoneOffset? =
    runCatching { OffsetDateTime.parse(time).offset }.getOrNull()?.takeIf { it != ZoneOffset.UTC }

/** The same trip with [zone] for the rides whose times came without one: they would show the time in UTC. */
internal fun TourPlan.withRideZones(zone: ZoneId?): TourPlan {
    if (zone == null || legs.none { it.transit?.lacksZone() == true }) return this
    return copy(
        legs = legs.map { leg ->
            val ride = leg.transit?.takeIf { it.lacksZone() } ?: return@map leg
            leg.copy(
                transit = ride.copy(
                    departureTimeZone = ride.departureTimeZone ?: zone.id,
                    arrivalTimeZone = ride.arrivalTimeZone ?: zone.id,
                ),
            )
        },
    )
}

private fun TransitLegDetails.lacksZone(): Boolean =
    isInUtc(departureTime, departureTimeZone) || isInUtc(arrivalTime, arrivalTimeZone)

/** A time with the offset of its place shows the right hour as it is. */
private fun isInUtc(time: String?, zone: String?): Boolean = time != null && zone == null && offsetOrNull(time) == null

/** How often times on the card are worked out again while nothing else changes; they show minutes. */
private const val CLOCK_TICK_MILLIS = 10_000L

/**
 * The moment, kept up to date: someone who stands still gets no new position, but the clock moves
 * on. It is read anew at once when [key] changes.
 */
@Composable
internal fun rememberNow(key: Any? = Unit): Instant {
    val now by produceState(Instant.now(), key) {
        value = Instant.now()
        while (true) {
            delay(CLOCK_TICK_MILLIS)
            value = Instant.now()
        }
    }
    return now
}
