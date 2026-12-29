package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.isDomestic
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.ui.copy.TransitCopy
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToLong

/** The clock of all places where Baidu plans rides. */
internal val MAINLAND_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

/** A trip whose parts add up to something else than this was changed on the way, and nobody knows when. */
private const val MOST_DEVIATION_SECONDS = 5 * 60.0

/** When somebody rides whom no timetable tells: they set out on time and never wait at a stop. */
internal data class RideEstimate(val leaves: ZonedDateTime, val arrives: ZonedDateTime) {
    /** At the stop with this [index] of the [count] on the way. They are taken to be equally far apart. */
    fun atStop(index: Int, count: Int): ZonedDateTime =
        leaves.plusSeconds(Duration.between(leaves, arrives).seconds * (index + 1) / (count + 1))

    fun inWords(now: Instant) = RideTimes(roughly(leaves, now, usual = null), roughly(arrives, now, usual = leaves))
}

internal fun roughly(moment: ZonedDateTime, now: Instant, usual: ZonedDateTime?): String =
    TransitCopy.roughly(clockAt(moment, now, usual))

/**
 * When each of these [sections] of the trip begins, where Baidu planned it: its metros and buses have
 * no timetable. Null after the first train, because nobody knows which one the user takes.
 */
internal fun TourPlan.estimatedStarts(sections: List<TransitJourneySection>): List<ZonedDateTime?> {
    val nothing = sections.map { null }
    if (!mapProvider.isDomestic || legs.any { it.transit?.departureTime != null }) return nothing
    val start = departureTime?.let { timeAtStopOrNull(it, MAINLAND_ZONE.id) } ?: return nothing
    if (!addsUp(sections)) return nothing
    return sections.runningFold(start as ZonedDateTime?) { begins, section ->
        begins?.takeUnless { section.hasTrain() }?.plusSeconds(section.secondsOfLegs())?.plusMinutes(stayAt(section.destinationPointId).toLong())
    }.dropLast(1)
}

/** Changing trains takes longer than the legs say, and by how much AMap does not tell. */
private fun TourPlan.addsUp(sections: List<TransitJourneySection>): Boolean {
    val from = departureTime?.let(::timetableMillisOrNull) ?: return false
    val to = arrivalTime?.let(::timetableMillisOrNull) ?: return false
    val stays = sections.dropLast(1).sumOf { stayAt(it.destinationPointId) } * SECONDS_PER_MINUTE
    val left = (to - from) / MILLIS_PER_SECOND - stays - sections.sumOf { it.secondsOfLegs() }
    return abs(left) <= MOST_DEVIATION_SECONDS || (left > 0.0 && sections.any { it.hasTrain() })
}

private const val SECONDS_PER_MINUTE = 60.0

/** For each of these rows of a part that [begins] then, when its ride is there. Null for walks, and from the first train on. */
internal fun List<JourneyRow>.estimates(begins: ZonedDateTime?): List<RideEstimate?> {
    val starts = runningFold(begins) { at, row -> at?.takeUnless { row.leg.isTrain() }?.plusSeconds(row.leg.seconds()) }
    return mapIndexed { index, row ->
        val leaves = starts[index]?.takeIf { row.leg.transit != null && !row.leg.isTrain() } ?: return@mapIndexed null
        RideEstimate(leaves, leaves.plusSeconds(row.leg.seconds()))
    }
}

/** When this part ends if it [begins] then; null where a train is in it. */
internal fun TransitJourneySection.estimatedEnd(begins: ZonedDateTime?): ZonedDateTime? =
    begins?.takeUnless { hasTrain() }?.plusSeconds(secondsOfLegs())

private fun TransitJourneySection.hasTrain(): Boolean = legs.any(TourLeg::isTrain)

private fun TransitJourneySection.secondsOfLegs(): Long = legs.sumOf(TourLeg::durationSeconds).roundToLong()

private fun TourLeg.seconds(): Long = durationSeconds.roundToLong()

private fun TourLeg.isTrain(): Boolean = transit?.let { it.isExample || it.vehicleMode == TRAIN } == true

private const val TRAIN = "TRAIN"

/** When the first and the last ride of the day leave the first stop. */
internal fun TransitLegDetails.hoursInWords(): String? =
    listOfNotNull(firstDeparture?.let(TransitCopy::firstRide), lastDeparture?.let(TransitCopy::lastRide)).joinToString(" · ").ifEmpty { null }
