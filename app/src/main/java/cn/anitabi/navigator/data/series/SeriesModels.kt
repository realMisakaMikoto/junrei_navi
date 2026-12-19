package cn.anitabi.navigator.data.series

import kotlinx.serialization.Serializable

/**
 * Works that belong together. [members] are shown on the map as one: the seasons, films and side
 * stories of one story line and the other media telling the same story. [related] only share a
 * world with them, as a spin-off does, and are left for the user to add. Both hold works that
 * have places on the map, in Bangumi order; [members] includes the work asked about.
 *
 * [story] are the members in the medium of the work asked about, and only for them is this the
 * answer: a game two anime share leads to both, yet neither anime belongs to the other.
 */
@Serializable
data class SeriesGroup(
    val members: List<Long>,
    val related: List<Long> = emptyList(),
    val checkedAtMillis: Long = 0,
    val story: List<Long> = members,
)

sealed interface SeriesResult {
    data class Found(val group: SeriesGroup) : SeriesResult

    /** Nobody could be asked; trying again later may work. */
    data object Failed : SeriesResult
}

/** The works that have places on the map, with every name known for them. */
class SeriesCatalogue(private val namesById: Map<Long, List<String>>) {
    operator fun contains(id: Long): Boolean = id in namesById
    fun names(id: Long): List<String> = namesById[id].orEmpty()
}

/** Finds the works that belong with one work. */
interface SeriesLookup {
    /** What this phone already knows and may still rely on; asks nobody. */
    suspend fun remembered(subjectId: Long): SeriesGroup?

    /** [remembered], or the answer put together from Bangumi. */
    suspend fun find(subjectId: Long, catalogue: SeriesCatalogue): SeriesResult

    /** Knows no series, for screens and tests that need none. */
    object None : SeriesLookup {
        override suspend fun remembered(subjectId: Long): SeriesGroup? = null
        override suspend fun find(subjectId: Long, catalogue: SeriesCatalogue): SeriesResult =
            SeriesResult.Found(SeriesGroup(listOf(subjectId)))
    }
}

/** A Bangumi entry, on the map or not. */
internal data class SeriesEntry(val id: Long, val type: Int, val names: List<String>)

/** [entry] as another entry lists it, under the relation [label]. */
internal data class SeriesLink(val entry: SeriesEntry, val label: String)

/** Where the relations come from. Both calls return null for an entry without a public page. */
internal interface SeriesSource {
    suspend fun entry(id: Long): SeriesEntry?
    suspend fun links(id: Long): List<SeriesLink>?
}
