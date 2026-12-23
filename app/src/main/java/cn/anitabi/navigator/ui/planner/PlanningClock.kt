package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.region.localZoneOf
import cn.anitabi.navigator.core.routing.formatTransitDepartureTime
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * The time for planning, on the clock the places of a trip keep. AMap names neither the times of its
 * rides nor a zone, so the card shows the hours as they were asked for; asked for on the clock of a
 * phone from elsewhere, all of them would be off. Where the places do not tell their zone, nobody
 * knows better than the phone.
 */
internal class PlanningClock(private val clock: Clock, private val classify: (GeoPoint) -> TerritoryRegion?) {
    fun instant(): Instant = clock.instant()

    fun zoneOf(places: List<PilgrimagePoint>): ZoneId = ownZoneOf(places) ?: clock.zone

    /** This moment as the route services take it. */
    fun nowAt(places: List<PilgrimagePoint>): String =
        formatTransitDepartureTime(currentTransitPlanningTime(clock.withZone(zoneOf(places))).toOffsetDateTime())

    /** A route that leaves now is planned for the moment it is asked for, not for when it first was. */
    fun leavingNow(plan: TourPlan): TourPlan =
        if (plan.mode != TravelMode.TRANSIT || plan.transitTimeMode != TransitTimeMode.NOW) plan
        else plan.copy(departureTime = nowAt(plan.selectedPoints))

    /** The same moment for a chosen time that was stored on the clock of the phone. */
    fun withChosenTimeThere(plan: TourPlan): TourPlan {
        val zone = ownZoneOf(plan.selectedPoints) ?: return plan
        val chosen = plan.transitAnchorTime?.let(OffsetDateTime::parse) ?: return plan
        return plan.copy(transitAnchorTime = formatTransitDepartureTime(chosen.atZoneSameInstant(zone).toOffsetDateTime()))
    }

    private fun ownZoneOf(places: List<PilgrimagePoint>): ZoneId? =
        localZoneOf(places.map(PilgrimagePoint::coordinate), classify)
}
