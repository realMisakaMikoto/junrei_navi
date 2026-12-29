package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.ui.home.homeCities
import cn.anitabi.navigator.data.places.AreaIndex
import cn.anitabi.navigator.data.places.placeKey

data class DiscoveryCity(val name: String, val pointIds: Set<String>, val workCount: Int)
class PointAreas private constructor(val byId: Map<String, String>, val cities: List<DiscoveryCity>) {
    companion object {
        val Empty = PointAreas(emptyMap(), emptyList())

        internal fun from(points: List<DiscoveryPoint>, index: AreaIndex, check: () -> Unit = {}): PointAreas {
            val names = HashMap<String, String>()
            val groups = mutableMapOf<String, MutableSet<String>>()
            val works = mutableMapOf<String, MutableSet<Long>>()
            points.forEachIndexed { i, point ->
                if (i % 256 == 0) check()
                val city = index.label(point.coordinate) ?: return@forEachIndexed
                names[point.id] = city
                groups.getOrPut(city) { linkedSetOf() }.add(point.id)
                works.getOrPut(city) { hashSetOf() }.add(point.subjectId)
            }
            return PointAreas(names, groups.map { (city, ids) -> DiscoveryCity(city, ids, works.getValue(city).size) }
                .sortedWith(compareByDescending<DiscoveryCity> { it.workCount }.thenBy { it.name }))
        }
    }
}

data class DiscoverySearchResults(
    val subjects: List<DiscoverySubject> = emptyList(),
    val points: List<DiscoveryPoint> = emptyList(),
    val cities: List<DiscoveryCity> = emptyList(),
    val complete: Boolean = false,
    /** What was typed to get them, without the spaces around it; empty when nothing was looked for. */
    val query: String = "",
) {
    val isEmpty: Boolean get() = subjects.isEmpty() && points.isEmpty() && cities.isEmpty()

    val namesakes: Set<String> = namesakesAmong(points)
    internal val venues = cn.anitabi.navigator.data.journal.venueShots(points)
}

/** The places that share their name with another one of the same work, as several shots of one spot do. */
internal fun namesakesAmong(points: List<DiscoveryPoint>): Set<String> = points.groupBy { it.subjectId to it.displayName }.values
    .filter { it.size > 1 }
    .flatMapTo(hashSetOf()) { same -> same.map { it.id } }

/**
 * The folded names of everything that can be found, built for each published detail snapshot, never
 * for a camera movement. What [previous] already folded for the same work or place is taken over,
 * because the details arrive page by page.
 */
class DiscoverySearchIndex(
    snapshot: DiscoverySnapshot,
    previous: DiscoverySearchIndex? = null,
    locations: PointAreas? = null,
    checkCancellation: () -> Unit = {},
) {
    private val subjects: List<Named<DiscoverySubject>> = named(snapshot.subjects, previous?.subjects, checkCancellation) {
        searchNames(it.name, it.anime.name, it.englishName)
    }
    private val points: List<Named<DiscoveryPoint>> = named(snapshot.points, previous?.points, checkCancellation) {
        if (it.detailsLoaded) searchNames(it.nameCn?.stationSpelling(), it.name?.stationSpelling()) else searchNames()
    }
    private val cities = (locations?.cities ?: homeCities(snapshot.subjects, limit = Int.MAX_VALUE) { foldSearchText(it).text }
        .map { it.toDiscoveryCity() }).map { Named(it, searchNames(it.name, placeKey(it.name))) }
    private val complete = snapshot.detailsCurrent

    /** A temporary map picker shares the index, never the current search or its navigation state. */
    internal fun pickIds(query: String, check: () -> Unit = {}): Set<String> {
        val text = foldSearchText(query).text
        val place = placeKey(query)
        if (place.isBlank()) return emptySet()
        val works = subjects.filter { text in it.names.text }.mapTo(hashSetOf()) { it.item.id }
        val matches = cities.filter { place in it.names.text }.flatMapTo(hashSetOf()) { it.item.pointIds }
        points.forEachIndexed { i, point ->
            if (i % CHECK_EVERY == 0) check()
            if (point.item.subjectId in works || place in point.names.text) matches.add(point.item.id)
        }
        return matches
    }

    /**
     * What has [query] in one of its names. A name that is the query comes first, then those that
     * begin with it, those with a word that does, and the rest; among equals the works with more
     * places, the cities with more works, and the places nearer to [near].
     */
    fun search(query: String, near: GeoPoint? = null, checkCancellation: () -> Unit = {}): DiscoverySearchResults {
        val wanted = foldSearchText(query).text
        if (wanted.isEmpty()) return DiscoverySearchResults(complete = complete, query = query.trim())
        return DiscoverySearchResults(
            subjects = subjects.best(wanted, checkCancellation) { -it.pointIds.size.toDouble() },
            points = points.best(placeKey(query).ifBlank { wanted }, checkCancellation) { point ->
                near?.let { TourOptimizer.haversineMeters(it, point.coordinate) } ?: 0.0
            },
            cities = cities.best(placeKey(query).ifBlank { wanted }, checkCancellation) { -it.workCount.toDouble() },
            complete = complete,
            query = query.trim(),
        )
    }
}

private fun String.stationSpelling() = replace('駅', '站').replace('驛', '站').replace('驿', '站')

private class Named<T>(val item: T, val names: SearchText)

/** How many names are folded or compared before asking again whether anyone still waits for them. */
private const val CHECK_EVERY = 256

private fun <T : Any> named(
    items: List<T>,
    previous: List<Named<T>>?,
    checkCancellation: () -> Unit,
    names: (T) -> SearchText,
): List<Named<T>> = items.mapIndexed { index, item ->
    if (index % CHECK_EVERY == 0) checkCancellation()
    previous?.getOrNull(index)?.takeIf { it.item === item } ?: Named(item, names(item))
}

/** The items with [query] in a name, the best match first; among equal matches the lowest [weight]. */
private fun <T> List<Named<T>>.best(query: String, checkCancellation: () -> Unit, weight: (T) -> Double): List<T> =
    mapIndexedNotNull { index, named ->
        if (index % CHECK_EVERY == 0) checkCancellation()
        named.names.match(query)?.let { Found(named.item, it, weight(named.item)) }
    }.sortedWith(compareBy({ it.match }, { it.weight })).map { it.item }

private class Found<T>(val item: T, val match: SearchMatch, val weight: Double)

/** Bangumi selection can reuse known index coordinates when its detail API is metadata-only. */
internal fun DiscoverySnapshot.subjectSelection(subjectId: Long): PilgrimageData? {
    val subject = subjects.find { it.id == subjectId } ?: return null
    return PilgrimageData(
        anime = subject.anime,
        points = points.filter { it.subjectId == subjectId }.map { it.toPilgrimagePoint().copy(id = it.rawId) },
        expectedPointCount = subject.pointIds.size,
    )
}
