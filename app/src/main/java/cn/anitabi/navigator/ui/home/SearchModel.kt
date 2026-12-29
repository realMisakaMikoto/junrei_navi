package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SearchCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoverySearchResults
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.foldSearchText
import cn.anitabi.navigator.ui.search.BangumiSearch
import cn.anitabi.navigator.ui.search.BangumiStatus

/** What the search page shows, from top to bottom; no Compose, so it is tested on the JVM. */
internal data class SearchPage(
    val rows: List<SearchRow>,
    /** The text the results belong to; empty before anything was looked for. */
    val query: String = "",
    /** The page in one sentence for TalkBack. Empty while an answer is on its way, so that every answer is read out. */
    val spoken: String = "",
)

/** [key] names the row in the list and stays the same while the rows around it come and go. */
internal sealed interface SearchRow {
    val key: String

    data class Title(override val key: String, val text: String) : SearchRow
    data class Note(override val key: String, val text: String, val retry: SearchRetry? = null, val warning: Boolean = false) : SearchRow
    data class NotFound(val text: String) : SearchRow { override val key = "empty" }
    data class Work(override val key: String, val subject: DiscoverySubject) : SearchRow
    data class City(val city: DiscoveryCity) : SearchRow { override val key = "city:${city.name}" }
    data class CityChips(val cities: List<HomeCity>) : SearchRow { override val key = "cities" }
    data class Place(val point: DiscoveryPoint, val subtitle: String?, val frames: List<DiscoveryPoint> = emptyList()) : SearchRow {
        override val key = if (frames.size > 1) "venue:${point.id}" else "point:${point.id}"
    }
    data class More(val group: SearchGroup, val text: String) : SearchRow { override val key = "more:$group" }
    data class AskBangumi(val text: String) : SearchRow { override val key = "bangumi" }
    data class BangumiWork(val anime: Anime, val subtitle: String?) : SearchRow { override val key = "bangumi:${anime.subjectId}" }
}

/** Each revealed frame is a separate lazy row, even for a venue with dozens of shots. */
internal fun List<SearchRow>.withExpandedVenues(
    expanded: List<String>, subjects: Map<Long, DiscoverySubject>,
): List<SearchRow> {
    if (expanded.isEmpty()) return this
    return buildList {
        for (row in this@withExpandedVenues) {
            add(row)
            if (row is SearchRow.Place && row.key in expanded) row.frames.forEach { frame ->
                val subtitle = listOfNotNull(spotTiming(frame), subjects[frame.subjectId]?.name).joinToString(" · ")
                add(SearchRow.Place(frame, subtitle))
            }
        }
    }
}

/** Who is asked once more when something did not come. */
internal enum class SearchRetry { PLACES, BANGUMI }

/** What can be found on the phone, in the order of the page. */
internal enum class SearchGroup(val title: (Int) -> String, val showAll: (Int) -> String) {
    WORKS(SearchCopy::works, SearchCopy::allWorks),
    CITIES(SearchCopy::cities, SearchCopy::allCities),
    POINTS(SearchCopy::points, SearchCopy::allPoints),
}

/** A short word is in thousands of names; more rows of one kind than this would bury the kinds below. */
internal const val SEARCH_GROUP_LIMIT = 8

/** Before anything is typed: the way back to the works seen last, and cities to look around in. */
internal fun searchStartPage(discovery: DiscoveryUiState, subjects: Map<Long, DiscoverySubject>): SearchPage {
    val missing = missingPlaces(discovery.data)
    val recent = recentWorks(discovery.recentSubjectIds, subjects)
    val cities = if (discovery.listMode) emptyList() else discovery.areas?.cities?.take(HOME_CITY_LIMIT)
        ?.map { HomeCity(it.name, it.workCount, it.pointIds) } ?: citiesToVisit(discovery.data.snapshot?.subjects.orEmpty())
    val rows = buildList {
        missing?.let(::add)
        if (recent.isNotEmpty()) {
            add(SearchRow.Title("recent-title", HomeCopy.RECENT))
            recent.mapTo(this) { SearchRow.Work("recent:${it.id}", it) }
        }
        if (cities.isNotEmpty()) {
            add(SearchRow.Title(titleKey(SearchGroup.CITIES), HomeCopy.CITIES))
            add(SearchRow.CityChips(cities))
        }
    }
    return SearchPage(rows, spoken = missing?.text.orEmpty())
}

/**
 * What was [found] for [typed]: first on the phone, then at Bangumi. What was found may still
 * belong to the text of a moment ago, and an [overdue] answer is worth a word.
 */
internal fun searchResultPage(
    typed: String,
    discovery: DiscoveryUiState,
    found: DiscoverySearchResults,
    bangumi: BangumiSearch?,
    subjects: Map<Long, DiscoverySubject>,
    unfolded: Set<SearchGroup> = emptySet(),
    overdue: Boolean = false,
): SearchPage {
    val data = discovery.data
    // A city is a place to take the map to, so there is none to offer while the map is not there.
    val results = if (discovery.listMode && found.cities.isNotEmpty()) found.copy(cities = emptyList()) else found
    val asked = bangumi?.takeIf { it.query == typed }
    val status = missingPlaces(data) ?: if (results.query.isEmpty()) waiting(overdue) else incompletePlaces(data, results)
    val notFound = notFound(typed, results, asked)
    val rows = buildList {
        status?.let(::add)
        addGroup(SearchGroup.WORKS, results.subjects, unfolded) { SearchRow.Work("work:${it.id}", it) }
        addGroup(SearchGroup.CITIES, results.cities, unfolded) { SearchRow.City(it) }
        val grouped = results.venues.size < results.points.size
        val scopes = results.points.mapNotNull { discovery.areas?.byId?.get(it.id) }.distinct().size
        val sizes = if (grouped) listOfNotNull(
            "$scopes 个片区".takeIf { scopes > 1 }, "${results.venues.size} 个地点", "${results.points.size} 个镜头",
        ).joinToString(" · ") else null
        addGroup(SearchGroup.POINTS, results.venues, unfolded, sizes) { frames ->
            val first = frames.first()
            SearchRow.Place(first, placeLine(first, results.namesakes, subjects), frames)
        }
        notFound?.let(::add)
        addAll(bangumiRows(typed, asked, subjects, saidAbove = notFound != null))
    }
    return SearchPage(rows, results.query, spoken(typed, results, asked, status))
}

/** The cities to choose from. A city whose name is written in several ways is one of them, as it is among the results. */
internal fun citiesToVisit(subjects: List<DiscoverySubject>): List<HomeCity> = homeCities(subjects) { foldSearchText(it).text }

private fun missingPlaces(data: DiscoveryState): SearchRow.Note? = when (homeDataStatus(data)) {
    HomeDataStatus.LOADING -> SearchRow.Note(STATUS_KEY, CommonCopy.LOADING)
    HomeDataStatus.FAILED -> SearchRow.Note(STATUS_KEY, WorkCopy.COULD_NOT_LOAD, SearchRetry.PLACES, warning = true)
    else -> null
}

private fun waiting(overdue: Boolean) = if (overdue) SearchRow.Note(STATUS_KEY, CommonCopy.LOADING) else null

/** Why something may be missing from the results; null when all places were looked through. */
private fun incompletePlaces(data: DiscoveryState, results: DiscoverySearchResults): SearchRow.Note? {
    if (results.complete) return null
    return when (homeDataStatus(data)) {
        HomeDataStatus.PARTIAL -> SearchRow.Note(STATUS_KEY, HomeCopy.PARTIAL)
        HomeDataStatus.OFFLINE -> SearchRow.Note(STATUS_KEY, SearchCopy.OFFLINE, SearchRetry.PLACES)
        // The last places have only just arrived, and the results with them come in a moment.
        else -> if (data.detailsCurrent) null else SearchRow.Note(STATUS_KEY, SearchCopy.INCOMPLETE, SearchRetry.PLACES)
    }
}

/** The best of a kind under its title, and a row that asks for the rest. */
private fun <T> MutableList<SearchRow>.addGroup(group: SearchGroup, found: List<T>, unfolded: Set<SearchGroup>, title: String? = null, row: (T) -> SearchRow) {
    if (found.isEmpty()) return
    // A row that stands for one other row takes as much room as that row itself.
    val showsAll = group in unfolded || found.size <= SEARCH_GROUP_LIMIT + 1
    add(SearchRow.Title(titleKey(group), title ?: group.title(found.size)))
    (if (showsAll) found else found.take(SEARCH_GROUP_LIMIT)).mapTo(this, row)
    if (!showsAll) add(SearchRow.More(group, group.showAll(found.size)))
}

/** Said once, and only when everyone who was asked has answered for the text in the field. */
private fun notFound(typed: String, results: DiscoverySearchResults, asked: BangumiSearch?): SearchRow.NotFound? {
    if (results.query != typed || !results.isEmpty) return null
    return when (asked?.status) {
        null, BangumiStatus.FAILED, BangumiStatus.OFFLINE -> SearchRow.NotFound(SearchCopy.empty(typed))
        BangumiStatus.ASKING -> null
        BangumiStatus.ANSWERED -> if (asked.works.isEmpty()) SearchRow.NotFound(SearchCopy.bangumiEmpty(typed)) else null
    }
}

private fun bangumiRows(
    typed: String,
    asked: BangumiSearch?,
    subjects: Map<Long, DiscoverySubject>,
    saidAbove: Boolean,
): List<SearchRow> = when (asked?.status) {
    null -> listOf(SearchRow.AskBangumi(SearchCopy.searchBangumi(typed)))
    BangumiStatus.ASKING -> listOf(
        SearchRow.Title(BANGUMI_TITLE_KEY, SearchCopy.BANGUMI_RESULTS),
        SearchRow.Note(BANGUMI_STATUS_KEY, CommonCopy.LOADING),
    )
    BangumiStatus.FAILED -> listOf(SearchRow.Note(BANGUMI_STATUS_KEY, SearchCopy.BANGUMI_FAILED, SearchRetry.BANGUMI, warning = true))
    BangumiStatus.OFFLINE -> listOf(SearchRow.Note(BANGUMI_STATUS_KEY, SearchCopy.BANGUMI_OFFLINE, SearchRetry.BANGUMI, warning = true))
    BangumiStatus.ANSWERED -> when {
        asked.works.isNotEmpty() -> listOf(SearchRow.Title(BANGUMI_TITLE_KEY, SearchCopy.bangumiWorks(asked.works.size))) +
            asked.works.map { SearchRow.BangumiWork(it, bangumiLine(it, subjects[it.subjectId])) }
        saidAbove -> emptyList()
        else -> listOf(SearchRow.Note(BANGUMI_STATUS_KEY, SearchCopy.bangumiEmpty(typed)))
    }
}

/** Where a work can be visited when the map has it, or else the name it has at home. */
private fun bangumiLine(anime: Anime, onMap: DiscoverySubject?): String? =
    onMap?.let(::workLine) ?: anime.name.takeIf { anime.nameCn != null && it != anime.nameCn }

private fun spoken(typed: String, results: DiscoverySearchResults, asked: BangumiSearch?, status: SearchRow.Note?): String =
    when (asked?.status) {
        BangumiStatus.ASKING -> CommonCopy.LOADING
        BangumiStatus.FAILED -> SearchCopy.BANGUMI_FAILED
        BangumiStatus.OFFLINE -> SearchCopy.BANGUMI_OFFLINE
        BangumiStatus.ANSWERED -> if (asked.works.isEmpty()) SearchCopy.bangumiEmpty(typed) else SearchCopy.bangumiFound(asked.works.size)
        null -> when {
            results.query.isEmpty() -> status?.text.orEmpty()
            results.query != typed -> ""
            results.isEmpty -> SearchCopy.empty(typed)
            else -> SearchCopy.found(results.subjects.size, results.cities.size, results.venues.size, results.points.size)
        }
    }

private fun titleKey(group: SearchGroup) = "title:$group"

private const val STATUS_KEY = "status"
internal const val BANGUMI_TITLE_KEY = "bangumi-title"
private const val BANGUMI_STATUS_KEY = "bangumi-status"
