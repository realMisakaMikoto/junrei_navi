package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.timetableMillisOrNull
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.GuidanceCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.navigation.endsOnTheWay
import cn.anitabi.navigator.ui.navigation.goalOf
import cn.anitabi.navigator.ui.navigation.isRide
import cn.anitabi.navigator.ui.navigation.lengthIfKnown
import cn.anitabi.navigator.ui.navigation.namesOnlyTheGoal
import cn.anitabi.navigator.ui.navigation.placeName
import cn.anitabi.navigator.ui.navigation.rideName

/** The walks and rides that lead to one place of the trip, or at its end back to the start. */
internal data class TransitJourneySection(
    val legs: List<TourLeg>,
    /** Null for the way back to the start. */
    val destinationPointId: String?,
)

internal fun groupTransitJourneySections(legs: List<TourLeg>): List<TransitJourneySection> {
    val result = mutableListOf<TransitJourneySection>()
    val pending = mutableListOf<TourLeg>()
    legs.forEach { leg ->
        pending += leg
        if (leg.destinationPointId != null) {
            result += TransitJourneySection(pending.toList(), leg.destinationPointId)
            pending.clear()
        }
    }
    if (pending.isNotEmpty()) result += TransitJourneySection(pending.toList(), null)
    return result
}

/** Where these walks and rides lead to in the end. */
internal fun TransitJourneySection.title(plan: TourPlan): String =
    if (destinationPointId == null) TransitCopy.BACK_TO_START
    else TransitCopy.goTo(placeName(plan, destinationPointId) ?: TransitCopy.NEXT_STOP)

/** Where the place a part leads to stands in the order, so it has the number it has on the map; the way back comes last. */
internal fun TourPlan.placeOf(section: TransitJourneySection): Int =
    orderedPoints.indexOfFirst { it.id == section.destinationPointId }.takeIf { it >= 0 } ?: orderedPoints.size

/**
 * How long this part takes. With a timetable that includes the waits between its rides, which no
 * single leg counts.
 */
internal fun TransitJourneySection.travelSeconds(): Double {
    val underWay = legs.sumOf(TourLeg::durationSeconds)
    val first = legs.indexOfFirst(TourLeg::isRide)
    val last = legs.indexOfLast(TourLeg::isRide)
    val departure = legs.getOrNull(first)?.transit?.departureTime?.let(::timetableMillisOrNull) ?: return underWay
    val arrival = legs[last].transit?.arrivalTime?.let(::timetableMillisOrNull) ?: return underWay
    val onFoot = (legs.take(first) + legs.drop(last + 1)).sumOf(TourLeg::durationSeconds)
    return (onFoot + (arrival - departure) / MILLIS_PER_SECOND).coerceAtLeast(underWay)
}

internal const val MILLIS_PER_SECOND = 1_000.0

/** How long this part takes, and how far it goes, as far as that is known. */
internal fun TransitJourneySection.lengthInWords(): String {
    val distance = legs.lengthIfKnown()?.let(::distanceOrNull)
    return listOfNotNull(CommonCopy.travelTime(travelSeconds()), distance).joinToString(" · ")
}

/** How long a walk or a taxi takes, and how far it goes. */
internal fun TourLeg.lengthInWords(): String = TransitCopy.about(CommonCopy.travelTime(durationSeconds), distanceOrNull(distanceMeters))

/** How far the user walks on the whole trip; null where there is no walk. */
internal fun TourPlan.walkInWords(): String? =
    distanceOrNull(legs.filter { it.mode == TravelMode.WALK }.sumOf(TourLeg::distanceMeters))

/** Null without a length: there is no way, or nobody knows how long it is, and in words the least is 10 米. */
private fun distanceOrNull(meters: Double): String? = meters.takeIf { it > 0.0 }?.let(CommonCopy::distance)

/** One walk or ride as the plan lists it. */
internal data class JourneyRow(
    val leg: TourLeg,
    /** The line of a ride; where a walk or a taxi leads. */
    val title: String,
    /** The turns of a walk, as far as the route service names any. */
    val directions: List<String> = emptyList(),
    /** How long the user waits for a ride at its stop, where the ride before it says so. */
    val waitSeconds: Double? = null,
)

/** Where this part begins: at the place before it, and the first one where the whole trip does. */
internal fun TransitJourneySection.startName(plan: TourPlan): String =
    plan.orderedPoints.getOrNull(plan.placeOf(this) - 1)?.let { placeName(plan, it.id) }
        ?: plan.endsOnTheWay().start
        ?: GuidanceCopy.START

/** Where it ends, on the way back at the start. */
internal fun TransitJourneySection.endName(plan: TourPlan): String =
    placeName(plan, destinationPointId) ?: if (destinationPointId == null) GuidanceCopy.START else TransitCopy.NEXT_STOP

/** The walks and rides of this part in their order. A walk is one row however many turns it has. */
internal fun TransitJourneySection.rows(plan: TourPlan): List<JourneyRow> {
    val steps = legs.withJoinedWalks().withoutEmptyWalks()
    return steps.mapIndexed { index, leg ->
        if (leg.isRide()) return@mapIndexed JourneyRow(leg, leg.rideName(), waitSeconds = steps.waitBefore(index))
        val goal = goalOf(plan, steps.drop(index))
        if (leg.mode == TravelMode.DRIVE) return@mapIndexed JourneyRow(leg, GuidanceCopy.taxiTo(goal))
        JourneyRow(leg, GuidanceCopy.walkTo(goal), leg.turns())
    }
}

/** The whole trip in short: its rides and taxis, and the walks that take a minute or more. */
internal fun TourPlan.wayInShort(from: Int = 0, showCurrent: Boolean = false): List<TourLeg> =
    legs.drop(from.coerceAtLeast(0)).withJoinedWalks().filterIndexed { i, leg ->
        showCurrent && (i == 0 || leg.distanceMeters > 0 || leg.durationSeconds > 0) ||
            leg.mode != TravelMode.WALK || leg.durationSeconds >= LEAST_WALK_SECONDS
    }

private const val LEAST_WALK_SECONDS = 60.0

private fun TourLeg.turns(): List<String> =
    steps.map(RouteStep::instruction).filterNot { it.isBlank() || namesOnlyTheGoal(it) }

/**
 * Between two stops at the same spot some services list a walk of no length, which is no step. At
 * the end of a part it is the one that names the place, and the step before it leads there.
 */
private fun List<TourLeg>.withoutEmptyWalks(): List<TourLeg> {
    val steps = filter { it.isRide() || it.distanceMeters > 0.0 || it.durationSeconds > 0.0 }.ifEmpty { return this }
    return steps.dropLast(1) + steps.last().copy(destinationPointId = last().destinationPointId)
}

/** A walk that comes in several legs is one row like any other walk. */
private fun List<TourLeg>.withJoinedWalks(): List<TourLeg> = fold(emptyList()) { rows, leg ->
    val before = rows.lastOrNull()
    if (before?.mode != TravelMode.WALK || leg.mode != TravelMode.WALK) return@fold rows + leg
    rows.dropLast(1) + before.copy(
        to = leg.to,
        geometry = before.geometry + leg.geometry,
        steps = before.steps + leg.steps,
        distanceMeters = before.distanceMeters + leg.distanceMeters,
        durationSeconds = before.durationSeconds + leg.durationSeconds,
        destinationPointId = leg.destinationPointId,
    )
}
