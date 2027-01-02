package cn.anitabi.navigator.core.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** User inputs only. Route responses, navigation progress and public catalogs stay elsewhere. */
@Serializable
data class PlannerDraft(
    val draftId: String,
    val selectedAnimes: List<Anime>,
    val displayAnime: Anime,
    val selectedPoints: List<PilgrimagePoint>,
    val manualOrderPointIds: List<String> = selectedPoints.map(PilgrimagePoint::id),
    val manualOrderRequested: Boolean = false,
    val mode: TravelMode = TravelMode.WALK,
    val objective: RouteObjective = RouteObjective.FASTEST,
    val endPolicy: EndPolicy = EndPolicy.OPEN,
    val startPointId: String? = selectedPoints.firstOrNull()?.id,
    val useCurrentLocation: Boolean = false,
    /** Fixed user-owned start of a saved tour; a live-location rule does not capture a new fix. */
    val savedStart: GeoPoint? = null,
    val fixedEndPointId: String? = selectedPoints.lastOrNull()?.id,
    val dwellMinutesInput: String = "15",
    val transitTimeMode: TransitTimeMode = TransitTimeMode.NOW,
    val transitDate: String,
    val transitTime: String,
    val transitZoneId: String,
    val transitRoutingPreference: TransitRoutingPreference = TransitRoutingPreference.RECOMMENDED,
    val transitTravelModes: Set<TransitTravelMode> = emptySet(),
    val sourceTourId: String? = null,
    /** Set only after a matching generation is saved; ordinary input edits invalidate this link. */
    val generatedTourId: String? = null,
    val schedule: DaySchedule? = null,
    /** A private start chosen without positioning. It is not a visit or a work. */
    val manualOrigin: PilgrimagePoint? = null,
    /** Raw IDs of still-selected bulk additions by work, in undo order (newest last). */
    val addedBatches: Map<Long, List<List<String>>> = emptyMap(),
) {
    fun withValidEndpointOrder(): PlannerDraft {
        val start = startPointId?.takeUnless { useCurrentLocation }
        val end = fixedEndPointId?.takeIf { endPolicy == EndPolicy.FIXED && it != start }
        val middle = manualOrderPointIds.filterNot { it == start || it == end }
        return copy(manualOrderPointIds = listOfNotNull(start) + middle + listOfNotNull(end))
    }

    /**
     * The id of a place with the number of its work. Trips from before v0.2 name their places without
     * it: those belong to the only work, or to the one the trip was planned with when a later stop
     * brought another. Null when nothing tells.
     */
    fun scopedPointId(id: String): String? {
        if (WORK_SEPARATOR in id) return id
        val work = selectedAnimes.singleOrNull() ?: selectedAnimes.find { it.subjectId == displayAnime.subjectId }
        return work?.let { "${it.subjectId}$WORK_SEPARATOR$id" }
    }

    fun validate() {
        require(draftId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(generatedTourId == null || generatedTourId.isNotBlank())
        require(selectedAnimes.isNotEmpty())
        require(selectedAnimes.map(Anime::subjectId).distinct().size == selectedAnimes.size)
        val ids = selectedPoints.mapTo(hashSetOf(), PilgrimagePoint::id)
        require(ids.size == selectedPoints.size && ids.none(String::isBlank))
        val subjects = selectedAnimes.mapTo(hashSetOf(), Anime::subjectId)
        require(ids.all { id -> scopedPointId(id)?.substringBefore(WORK_SEPARATOR)?.toLongOrNull() in subjects })
        require(manualOrderPointIds.size == ids.size && manualOrderPointIds.toSet() == ids)
        require(startPointId == null || startPointId in ids)
        require(fixedEndPointId == null || fixedEndPointId in ids)
        require(!useCurrentLocation || startPointId == null)
        require(manualOrigin == null || (!useCurrentLocation && startPointId == null && manualOrigin.name.isNotBlank()))
        require(dwellMinutesInput.length <= 3 && dwellMinutesInput.all(Char::isDigit))
        LocalDate.parse(transitDate)
        LocalTime.parse(transitTime)
        ZoneId.of(transitZoneId)
        schedule?.let { day ->
            day.start
            day.deadline
            require(day.returnPointId == null || day.returnPointId in ids && endPolicy == EndPolicy.FIXED && fixedEndPointId == day.returnPointId)
            require(day.returnBy == null || day.returnPointId != null)
        }
    }
}
