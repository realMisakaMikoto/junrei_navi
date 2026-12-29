package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.NoticePresentation
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitDetails
import cn.anitabi.navigator.data.network.backend.BackendTransitNotice
import cn.anitabi.navigator.data.network.backend.BackendTransitStop

/** What a route service says about a ride, on the [line] and in the [colors] its signs have. */
internal fun BackendTransitDetails.toRide(line: LineName, colors: LineColors?, vehicleMode: String) = TransitLegDetails(
    vehicleMode = vehicleMode,
    line = line.line,
    lineColor = colors?.ground,
    lineTextColor = colors?.words,
    direction = line.direction,
    service = service?.takeIf(String::isNotBlank),
    departureStop = departureStop,
    arrivalStop = arrivalStop,
    stopCount = stopCount,
    departureTime = departureTime,
    arrivalTime = arrivalTime,
    scheduledDepartureTime = scheduledDepartureTime,
    scheduledArrivalTime = scheduledArrivalTime,
    departureTimeZone = departureTimeZone,
    arrivalTimeZone = arrivalTimeZone,
    departurePlatform = departurePlatform?.takeIf(String::isNotBlank),
    arrivalPlatform = arrivalPlatform?.takeIf(String::isNotBlank),
    departureEntrance = departureEntrance?.takeIf(String::isNotBlank),
    arrivalExit = arrivalExit?.takeIf(String::isNotBlank),
    intermediateStops = stops.filter { it.name.isNotBlank() }.map(BackendTransitStop::toStop),
    notices = notices.filter { it.title.isNotBlank() }.map(BackendTransitNotice::toNotice),
    laterDepartures = laterDepartures,
    realtime = realtime,
    firstDeparture = firstDeparture?.takeIf(String::isNotBlank),
    lastDeparture = lastDeparture?.takeIf(String::isNotBlank),
)

private fun BackendTransitStop.toStop() =
    RideStop(name, arrivalTime, departureTime, scheduledArrivalTime, scheduledDepartureTime, platform?.takeIf(String::isNotBlank), coordinate)

private fun BackendTransitNotice.toNotice() = RideNotice(
    title, text?.takeIf(String::isNotBlank), updatedAt,
    presentation = when (presentation) {
        "GOOGLE_WARNING" -> NoticePresentation.GOOGLE_WARNING
        "GOOGLE_INFO" -> NoticePresentation.GOOGLE_INFO
        null -> if (affectsRide == true) NoticePresentation.RIDE_WARNING else NoticePresentation.INFORMATION
        else -> NoticePresentation.INFORMATION
    },
    summary = summary?.takeIf(String::isNotBlank),
)
