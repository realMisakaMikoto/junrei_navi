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

/** What several works chosen together are shown as. Named after the first: several trips of "2 部作品" could not be told apart. */
internal fun jointWorkOf(works: List<Anime>): Anime {
    val titles = works.filter { it.subjectId > 0 }.ifEmpty { works }
    val first = titles.first()
    val title = first.nameCn ?: first.name
    return Anime(
        subjectId = 0,
        name = titles.joinToString(" + ") { it.name },
        nameCn = if (titles.size == 1) title else "《$title》等 ${titles.size} 部作品",
        imageUrl = first.imageUrl,
    )
}

/**
 * This trip with the name it should have after its places were changed, which were those of [before]. One of several
 * works says how many they are, and stays named after the same one for as long as it goes there.
 */
internal fun TourPlan.namedAfterItsWorks(before: TourPlan): TourPlan {
    val former = worksOf(anime, before.selectedPoints)
    val works = worksOf(anime, selectedPoints)
    if (!anime.isJoint || former.toSet() == works.toSet()) return this
    val namesake = works.find { anime.nameCn == jointWorkOf(listOf(it) + (former - it)).nameCn }
    val first = namesake?.copy(imageUrl = anime.imageUrl) ?: works.first().let { it.copy(imageUrl = pictureOf(it)) }
    val others = works.filter { it.subjectId != first.subjectId }
    return copy(anime = if (others.isEmpty()) first else jointWorkOf(listOf(first) + others))
}

/** Nothing on the way knows the cover of a work, so one of its places stands for it. */
private fun TourPlan.pictureOf(work: Anime): String? = selectedPoints
    .filter { it.id.startsWith("${work.subjectId}$WORK_SEPARATOR") }
    .firstNotNullOfOrNull(PilgrimagePoint::imageUrl)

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

/** The number of the work a trip is named after, whose cover stands for all of it. */
internal fun StoredTourV2.namesakeId(): Long? {
    if (!displayAnime.isJoint) return displayAnime.subjectId
    val namesake = selectedAnimes.find { displayAnime.nameCn?.startsWith("《${it.nameCn ?: it.name}》") == true }
    return (namesake ?: selectedAnimes.firstOrNull { it.subjectId > 0 })?.subjectId
}

/** Several works chosen together are shown as one that has no number of its own. */
private val Anime.isJoint: Boolean get() = subjectId == 0L
