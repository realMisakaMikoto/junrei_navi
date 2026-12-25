package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.series.SeriesCatalogue
import cn.anitabi.navigator.data.series.SeriesGroup
import cn.anitabi.navigator.data.series.SeriesResult

/**
 * Which works the map shows. It follows the card, so going back brings the other places back
 * without anyone having to remember what was hidden.
 */
data class DiscoveryScope(
    /** The work whose card is open, or lies right under an open place. */
    val openId: Long? = null,
    /** The works on the map; empty means every work. */
    val shownIds: Set<Long> = emptySet(),
    /** The works kept on the map until the user lets go of them. */
    val pinnedIds: Set<Long> = emptySet(),
) {
    val isLimited: Boolean get() = shownIds.isNotEmpty()
    fun shows(subjectId: Long): Boolean = !isLimited || subjectId in shownIds
}

/** What is known about the series of the open work; no [result] yet while it is being looked up. */
data class DiscoverySeries(val subjectId: Long, val result: SeriesResult? = null) {
    private val group: SeriesGroup? get() = (result as? SeriesResult.Found)?.group
    val members: List<Long> get() = group?.members.orEmpty()
    val related: List<Long> get() = group?.related.orEmpty()
    val failed: Boolean get() = result == SeriesResult.Failed
}

/** This answer for [subjectId] too when it is a member, so stepping through a series never blanks the map. */
internal fun DiscoverySeries?.handedTo(subjectId: Long): DiscoverySeries =
    if (this != null && subjectId in members) copy(subjectId = subjectId) else DiscoverySeries(subjectId)

/** The work the card is about: a place, its overlapping neighbours and the list of works lie on top of it. */
internal fun openWork(stack: List<DiscoveryPanel>): Long? {
    val panel = stack.lastOrNull { it !is DiscoveryPanel.Point && it != DiscoveryPanel.Overlap && it != DiscoveryPanel.Shown }
    return (panel as? DiscoveryPanel.Subject)?.subjectId
}

/**
 * The works to show for a card [stack]: the pinned ones, the open one and its series. An open
 * place brings its own work along, so it can always be seen, and so do the [overlapIds] while their
 * list is open. [knownIds] are the works that have places; one that has none, or is gone, limits nothing.
 */
internal fun discoveryScope(
    stack: List<DiscoveryPanel>,
    pinned: Collection<Long>,
    series: DiscoverySeries?,
    knownIds: Set<Long>,
    overlapIds: List<String> = emptyList(),
    subjectOfPoint: (String) -> Long?,
): DiscoveryScope {
    val pinnedIds = pinned.filterTo(linkedSetOf()) { it in knownIds }
    val openId = openWork(stack)?.takeIf { it in knownIds }
    val ofSeries = series?.takeIf { it.subjectId == openId }?.members.orEmpty().filter { it in knownIds }
    val chosen = pinnedIds + listOfNotNull(openId) + ofSeries
    if (chosen.isEmpty()) return DiscoveryScope()
    val places = when (val top = stack.lastOrNull()) {
        is DiscoveryPanel.Point -> listOf(top.pointId)
        DiscoveryPanel.Overlap -> overlapIds
        else -> emptyList()
    }
    return DiscoveryScope(openId, chosen + places.mapNotNull(subjectOfPoint), pinnedIds)
}

/** This state with the works to show worked out again from its card, pins and series. */
internal fun DiscoveryUiState.rescoped(): DiscoveryUiState = copy(
    scope = discoveryScope(
        stack = panel.stack,
        pinned = pinnedSubjectIds,
        series = series,
        knownIds = data.snapshot?.placedSubjectIds().orEmpty(),
        overlapIds = overlapIds,
        subjectOfPoint = { pointsById[it]?.subjectId },
    ),
)

/** The names a series is recognised by, for the works that can be shown. */
internal fun DiscoverySnapshot.seriesCatalogue(): SeriesCatalogue = SeriesCatalogue(
    subjects.filter { it.pointIds.isNotEmpty() }
        .associate { it.id to listOfNotNull(it.anime.name, it.anime.nameCn, it.englishName) },
)

private fun DiscoverySnapshot.placedSubjectIds(): Set<Long> =
    subjects.filter { it.pointIds.isNotEmpty() }.mapTo(HashSet()) { it.id }
