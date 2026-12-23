package cn.anitabi.navigator.core.model

import cn.anitabi.navigator.ui.copy.TripCopy

/** Stands between the number of the work and the place itself in the id of a place. */
internal const val WORK_SEPARATOR = "::"

/**
 * The works a trip goes through: the one it was planned with, then those only its places tell of,
 * because a stop added on the way may belong to another work. The id of a place holds the number of
 * its work, and its name says the work's name in a trip of several.
 */
internal fun worksOf(shown: Anime, places: List<PilgrimagePoint>): List<Anime> {
    val planned = listOf(shown).filterNot(Anime::isJoint)
    val ofPlaces = places.groupBy { it.id.substringBefore(WORK_SEPARATOR, "").toLongOrNull() }
        .mapNotNull { (id, own) -> id?.let { Anime(subjectId = it, name = workNamedBy(own)) } }
    return (planned + ofPlaces).distinctBy(Anime::subjectId).ifEmpty { listOf(shown) }
}

private fun workNamedBy(places: List<PilgrimagePoint>): String =
    places.firstNotNullOfOrNull { placeNameOf(it.name).work?.takeIf(String::isNotBlank) } ?: TripCopy.OTHER_WORK

/** The [places] of a trip, each with the number of its work. The oldest trips leave it out: they have just the work [shown]. */
internal fun placeIdsOf(shown: Anime, places: List<PilgrimagePoint>): Set<String> =
    places.mapTo(hashSetOf()) { if (WORK_SEPARATOR in it.id) it.id else "${shown.subjectId}$WORK_SEPARATOR${it.id}" }

/** Records from before v0.5.1 name only the work the trip was planned with. */
internal fun StoredTourV2.withAllWorks(): StoredTourV2 = copy(selectedAnimes = worksOf(displayAnime, selectedPoints))

/**
 * Places of [work] as later stops of [trip]. Chosen from one work alone they do not say which one it
 * is, and where the trip goes through others nothing else would.
 */
internal fun laterStopsOf(work: Anime, places: List<PilgrimagePoint>, trip: TourPlan?): List<PilgrimagePoint> {
    val others = trip?.let { worksOf(it.anime, it.selectedPoints) }.orEmpty().filter { it.subjectId != work.subjectId }
    if (work.isJoint || others.isEmpty()) return places
    return places.map { it.copy(name = joinedPlaceName(work, it.name)) }
}

/** Several works chosen together are shown as one that has no number of its own. */
private val Anime.isJoint: Boolean get() = subjectId == 0L
