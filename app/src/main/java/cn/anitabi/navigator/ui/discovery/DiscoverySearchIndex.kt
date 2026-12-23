package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.PilgrimageData

data class DiscoveryCity(val name: String, val pointIds: Set<String>)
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
    checkCancellation: () -> Unit = {},
) {
    private val subjects: List<Named<DiscoverySubject>> = named(snapshot.subjects, previous?.subjects, checkCancellation) {
        searchNames(it.name, it.anime.name, it.englishName)
    }
    private val points: List<Named<DiscoveryPoint>> = named(snapshot.points, previous?.points, checkCancellation) {
        if (it.detailsLoaded) searchNames(it.nameCn, it.name) else searchNames()
    }
    private val cities = snapshot.subjects.filter { !it.city.isNullOrBlank() }
        .groupBy { foldSearchText(it.city!!).text }
        .map { (_, works) ->
            // The same city may be written in two ways; it is one row under the more common name.
            val name = works.groupingBy { it.city!! }.eachCount().maxBy { it.value }.key
            Named(DiscoveryCity(name, works.flatMapTo(linkedSetOf()) { it.pointIds }), searchNames(name))
        }
    private val complete = snapshot.detailsCurrent

    /**
     * What has [query] in one of its names. A name that is the query comes first, then those that
     * begin with it, those with a word that does, and the rest; among equals the works and cities
     * with more places, and the places nearer to [near].
     */
    fun search(
        query: String,
        complete: Boolean = this.complete,
        near: GeoPoint? = null,
        checkCancellation: () -> Unit = {},
    ): DiscoverySearchResults {
        val wanted = foldSearchText(query).text
        if (wanted.isEmpty()) return DiscoverySearchResults(complete = complete, query = query.trim())
        return DiscoverySearchResults(
            subjects = subjects.best(wanted, checkCancellation) { -it.pointIds.size.toDouble() },
            points = points.best(wanted, checkCancellation) { point ->
                near?.let { TourOptimizer.haversineMeters(it, point.coordinate) } ?: 0.0
            },
            cities = cities.best(wanted, checkCancellation) { -it.pointIds.size.toDouble() },
            complete = complete,
            query = query.trim(),
        )
    }
}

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
