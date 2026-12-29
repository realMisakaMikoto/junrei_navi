package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.images.samePlanningPoints
import cn.anitabi.navigator.data.repository.SavedTour
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/** The settings on screen, written over the draft they came from. */
internal fun PlannerUiState.toDraft(previous: PlannerDraft): PlannerDraft = previous.copy(
    mode = mode,
    objective = objective,
    endPolicy = endPolicy,
    startPointId = startPointId,
    useCurrentLocation = useCurrentLocation,
    manualOrigin = manualOrigin,
    fixedEndPointId = fixedEndPointId,
    manualOrderPointIds = (draftOrder.ifEmpty { selectedPoints }).map(PilgrimagePoint::id),
    manualOrderRequested = manualOrderRequested,
    dwellMinutesInput = dwellMinutesInput,
    schedule = schedule,
    transitTimeMode = transitTimeMode,
    transitDate = transitDate.toString(),
    transitTime = transitTime.toString(),
    transitZoneId = transitZoneId,
    transitRoutingPreference = transitRoutingPreference,
    transitTravelModes = transitTravelModes,
)

/** A new draft of the settings on screen. [works] are those of its places, [saved] is the trip it is a copy of. */
internal fun PlannerUiState.newDraft(works: List<Anime>, saved: SavedTour?): PlannerDraft = toDraft(
    PlannerDraft(
        draftId = UUID.randomUUID().toString(),
        selectedAnimes = works,
        displayAnime = requireNotNull(anime),
        selectedPoints = selectedPoints,
        transitDate = transitDate.toString(),
        transitTime = transitTime.toString(),
        transitZoneId = transitZoneId,
        sourceTourId = restoredTourId,
        savedStart = saved?.storedTour?.start,
    ),
)

/** A stored draft as the planner shows it; [saved] is the trip it is a copy of. */
internal fun PlannerDraft.toUiState(saved: SavedTour?): PlannerUiState {
    val pointsById = selectedPoints.associateBy(PilgrimagePoint::id)
    val shown = PlannerUiState(
        draftId = draftId,
        anime = displayAnime,
        selectedPoints = selectedPoints,
        mode = mode,
        objective = objective,
        endPolicy = endPolicy,
        startPointId = startPointId,
        useCurrentLocation = useCurrentLocation,
        manualOrigin = manualOrigin,
        fixedEndPointId = fixedEndPointId,
        dwellMinutesInput = dwellMinutesInput,
        schedule = schedule,
        transitTimeMode = transitTimeMode,
        transitDate = LocalDate.parse(transitDate),
        transitTime = LocalTime.parse(transitTime),
        transitZoneId = transitZoneId,
        transitRoutingPreference = transitRoutingPreference,
        transitTravelModes = transitTravelModes,
        draftOrder = manualOrderPointIds.map(pointsById::getValue),
        manualOrderRequested = manualOrderRequested,
        restoredTourId = sourceTourId,
        errorMessage = saved?.replanObstacle(),
    )
    return if (saved == null) shown else shown.withProgressOf(saved)
}

/** How far the saved trip has come, and with that where its next route begins. */
internal fun PlannerUiState.withProgressOf(saved: SavedTour): PlannerUiState {
    val progress = saved.currentProgress()
    // Where the place it begins at is the only one, the way leads there from the user.
    val hasOnePlace = saved.storedTour.selectedPoints.size == 1
    return copy(
        restoredNavigationState = progress.state,
        completedPointIds = progress.completedPointIds,
        replansFromHere = saved.storedTour.startPointId == null || hasOnePlace ||
            progress.placesReached(saved.storedTour).isNotEmpty(),
        savedStart = saved.storedTour.start,
    )
}

/** A saved trip as the planner shows it, with its times on the clock of [zone]. */
internal fun SavedTour.toUiState(zone: ZoneId, clock: Clock): PlannerUiState {
    val trip = storedTour.toUnresolvedPlan(plan.mapProvider, plan.regionDataVersion)
    val time = trip.transitAnchorTime
        ?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone) }.getOrNull() }
        ?: ZonedDateTime.now(clock.withZone(zone)).withSecond(0).withNano(0)
    return PlannerUiState(
        anime = storedTour.displayAnime,
        selectedPoints = storedTour.selectedPoints,
        mode = storedTour.mode,
        objective = storedTour.objective,
        endPolicy = storedTour.endPolicy,
        startPointId = storedTour.startPointId,
        fixedEndPointId = storedTour.fixedEndPointId,
        transitTimeMode = trip.chosenTimeMode(),
        transitDate = time.toLocalDate(),
        transitTime = time.toLocalTime(),
        transitZoneId = zone.id,
        transitRoutingPreference = storedTour.transitRoutingPreference,
        transitTravelModes = storedTour.transitTravelModes,
        transitProvider = plan.mapProvider.takeIf { storedTour.mode == TravelMode.TRANSIT },
        dwellMinutesInput = storedTour.dwellMinutes.toString(),
        schedule = storedTour.schedule,
        draftOrder = trip.orderedPoints,
        manualOrderRequested = storedTour.isOrderByHand,
    )
}

/**
 * The settings for walking this trip once more as a new one: the places in the order its page lists
 * them, from the same place if it began at one, and from wherever the user is if not.
 */
internal fun SavedTour.toUiStateAgain(zone: ZoneId, clock: Clock): PlannerUiState {
    val filled = toUiState(zone, clock)
    // Planned again on the way, a trip no longer names the place it began at, or names another one at that very spot.
    val startId = filled.draftOrder.firstOrNull()?.takeIf { it.coordinate == storedTour.start }?.id
    val time = LocalDateTime.of(filled.transitDate, filled.transitTime).atZone(zone)
    return filled.copy(
        startPointId = startId,
        useCurrentLocation = startId == null,
        fixedEndPointId = storedTour.fixedEndPointId ?: filled.draftOrder.lastOrNull { it.id != startId }?.id,
        transitTimeMode = if (time.toInstant() < clock.instant()) TransitTimeMode.NOW else filled.transitTimeMode,
        manualOrderRequested = true,
    )
}

/**
 * This draft as the planner opens it. One that was opened from a trip follows [saved], that trip as it is by now:
 * the app may have been closed just as it was planned again. Null when the two no longer are the same trip.
 */
internal fun PlannerDraft.openedFrom(saved: SavedTour?): PlannerDraft? =
    if (saved == null) takeIf { sourceTourId == null } else following(saved.storedTour).takeIf { it.matchesSavedInputs(saved) }

/** The draft of a saved trip after that trip changed, as when it was planned again from another start. */
internal fun PlannerDraft.following(stored: StoredTourV2): PlannerDraft = copy(
    savedStart = stored.start,
    startPointId = stored.startPointId,
    fixedEndPointId = stored.fixedEndPointId,
    manualOrderPointIds = stored.wholeOrder(),
    transitTimeMode = stored.toUnresolvedPlan().chosenTimeMode(),
)

/**
 * When the user wanted to leave. The record of a trip by road names a time of departure as well, but nobody
 * chose one: with that a new trip of its places would leave at a time that has passed.
 */
internal fun TourPlan.chosenTimeMode(): TransitTimeMode =
    if (mode == TravelMode.TRANSIT) transitTimeMode else TransitTimeMode.NOW

/** The same trip with the names and pictures its [places] have by now: they may come later than the places. */
internal fun TourPlan.withLooksOf(places: List<PilgrimagePoint>): TourPlan =
    copy(selectedPoints = selectedPoints.withLooksOf(places), orderedPoints = orderedPoints.withLooksOf(places))

/** The page with its [places] as they are known by now, in the list and in the route that is there already. */
internal fun PlannerUiState.withLooksOf(places: List<PilgrimagePoint>): PlannerUiState =
    copy(selectedPoints = places, draftOrder = draftOrder.withLooksOf(places), plan = plan?.withLooksOf(places))

private fun List<PilgrimagePoint>.withLooksOf(places: List<PilgrimagePoint>): List<PilgrimagePoint> {
    val byId = places.associateBy(PilgrimagePoint::id)
    return map { byId[it.id] ?: it }
}

/** Whether both lead through the same places in the same order, here or in the same map app. */
internal fun TourPlan.visitsLike(other: TourPlan): Boolean =
    externalMap == other.externalMap && orderedPoints.samePlanningPoints(other.orderedPoints)

/** Whether this draft still says the same as the trip it was opened from. */
private fun PlannerDraft.matchesSavedInputs(saved: SavedTour): Boolean {
    val stored = saved.storedTour
    val anchor = saved.plan.transitAnchorTime?.takeIf { mode == TravelMode.TRANSIT }?.let {
        OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of(transitZoneId))
    }
    val timeMatches = transitTimeMode == TransitTimeMode.NOW ||
        anchor != null && anchor.toLocalDate() == LocalDate.parse(transitDate) && anchor.toLocalTime() == LocalTime.parse(transitTime)
    // The time of departure in an older draft of a trip by road means nothing.
    val scheduleMatches = mode != TravelMode.TRANSIT || transitTimeMode == saved.plan.transitTimeMode && timeMatches
    return sourceTourId == stored.id && selectedAnimes.map(Anime::subjectId) == stored.selectedAnimes.map(Anime::subjectId) &&
        selectedPoints.samePlanningPoints(stored.selectedPoints) && manualOrderPointIds == stored.wholeOrder() &&
        savedStart == stored.start && startPointId == stored.startPointId && mode == stored.mode &&
        objective == stored.objective && endPolicy == stored.endPolicy && fixedEndPointId == stored.fixedEndPointId &&
        dwellMinutesInput == stored.dwellMinutes.toString() && schedule == stored.schedule && scheduleMatches &&
        transitRoutingPreference == stored.transitRoutingPreference && transitTravelModes == stored.transitTravelModes
}

/** Every place of the trip: a route planned again on the way holds only those that were left. */
private fun StoredTourV2.wholeOrder(): List<String> = toUnresolvedPlan().orderedPoints.map(PilgrimagePoint::id)
