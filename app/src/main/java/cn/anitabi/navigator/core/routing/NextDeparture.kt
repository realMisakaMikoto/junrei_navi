package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.data.network.ApiException
import java.time.Instant

internal fun TransitLegDetails.sameServiceAs(previous: TransitLegDetails): Boolean =
    !line.isNullOrBlank() && line == previous.line && vehicleMode == previous.vehicleMode &&
        !departureStop.isNullOrBlank() && departureStop == previous.departureStop &&
        if (!direction.isNullOrBlank() && !previous.direction.isNullOrBlank()) direction == previous.direction
        else !arrivalStop.isNullOrBlank() && arrivalStop == previous.arrivalStop

/** Compare whole journeys. A departure printed on the old card is only a hint for the second query. */
internal suspend fun nextJourney(
    previous: TransitLegDetails,
    start: Instant,
    accessSeconds: Double = 0.0,
    lookup: suspend (Instant) -> TransitJourney,
): TransitJourney {
    val old = previous.departureTime?.let(::timetableMillisOrNull)
    val accessMillis = (accessSeconds * 1000).toLong()
    val next = previous.laterDepartures.mapNotNull(::timetableMillisOrNull)
        .filter { it > (old ?: Long.MIN_VALUE) && it >= start.toEpochMilli() + accessMillis }.minOrNull()
    fun TransitJourney.usable(): Boolean {
        var earliest = start.toEpochMilli()
        var first = true
        for (leg in legs) {
            val ride = leg.transit
            if (ride == null) {
                earliest += (leg.durationSeconds * 1000).toLong()
                continue
            }
            if (ride.cancelled) return false
            val leaves = ride.departureTime?.let(::timetableMillisOrNull)
            if (leaves != null && leaves + 1_000 < earliest) return false
            if (first && ride.sameServiceAs(previous)) {
                if (old != null && (leaves == null || leaves <= old)) return false
                if (leaves != null && leaves < start.toEpochMilli() + accessMillis) return false
            }
            first = false
            val boarded = leaves ?: earliest
            earliest = ride.arrivalTime?.let(::timetableMillisOrNull) ?: (boarded + (leg.durationSeconds * 1000).toLong())
            if (earliest < boarded) return false
        }
        return !first
    }
    val fallback = try {
        lookup(start).takeIf { it.usable() }
    } catch (_: TransitSegmentUnavailableException) {
        null
    }
    val first = fallback?.firstRide()
    if (first != null && first.sameServiceAs(previous) &&
        (next == null || (first.departureTime?.let(::timetableMillisOrNull) ?: Long.MAX_VALUE) <= next)
    ) return fallback
    // Limit extra requests to one, only for the affected segment.
    val anchor = next?.let { it - accessMillis - 60_000 } ?: old?.plus(1_000)
    if (anchor != null && anchor > start.toEpochMilli()) {
        val alternative = try {
            lookup(Instant.ofEpochMilli(anchor)).takeIf { it.usable() }
        } catch (failure: ApiException) {
            if (fallback == null) throw failure
            null
        } catch (_: TransitSegmentUnavailableException) {
            null
        }
        if (alternative != null) {
            val choice = alternative.firstRide()
            if (fallback == null) return alternative
            if (choice?.sameServiceAs(previous) == true) {
                val originalTime = first?.departureTime?.let(::timetableMillisOrNull) ?: Long.MAX_VALUE
                val alternativeTime = choice.departureTime?.let(::timetableMillisOrNull) ?: Long.MAX_VALUE
                if (first?.sameServiceAs(previous) != true || alternativeTime < originalTime) return alternative
            }
        }
    }
    return fallback ?: throw TransitRideUnavailableException()
}

private fun TransitJourney.firstRide(): TransitLegDetails? = legs.firstNotNullOfOrNull(TourLeg::transit)
