package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import java.time.OffsetDateTime
import kotlin.math.roundToLong

/** Transitous only plans rides, so a stretch it cannot ride is walked on a Google walking route. */
internal fun RoutingProviderContext.walkingContext(): RoutingProviderContext =
    if (provider == MapProvider.TRANSITOUS) RoutingProviderContext.GOOGLE else this

/** A walk standing in for a ride, leaving or arriving at the time the ride was asked for. */
internal fun RoadRoute.toWalkingJourney(
    from: GeoPoint,
    to: GeoPoint,
    query: TransitJourneyQuery,
): TransitJourney {
    val walk = segments.singleOrNull()
        ?: throw ApiException.InvalidResponse(IllegalStateException("Walking connector must contain one segment"))
    val durationSeconds = walk.durationSeconds.roundToLong()
    val requestedDeparture = query.departureTime?.let(OffsetDateTime::parse)
    val requestedArrival = query.arrivalTime?.let(OffsetDateTime::parse)
    val departure = requestedDeparture ?: requireNotNull(requestedArrival).minusSeconds(durationSeconds)
    val arrival = requestedArrival ?: departure.plusSeconds(durationSeconds)
    return TransitJourney(
        legs = toTourLegs(
            points = listOf(from, to),
            mode = TravelMode.WALK,
            destinationPointIds = listOf(null),
        ),
        departureTime = formatTransitDepartureTime(departure),
        arrivalTime = formatTransitDepartureTime(arrival),
    )
}
