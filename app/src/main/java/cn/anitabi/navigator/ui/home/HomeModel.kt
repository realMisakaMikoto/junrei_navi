package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.mapProvider
import cn.anitabi.navigator.core.model.reachedCount
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.data.discovery.DiscoveryError
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.repository.TripRecord
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.TripsCopy
import cn.anitabi.navigator.ui.discovery.DiscoveryCity
import cn.anitabi.navigator.ui.discovery.DiscoveryNearbyEntry
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryPanelState
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import cn.anitabi.navigator.ui.discovery.map.boundsAround
import cn.anitabi.navigator.ui.discovery.namesakesAmong
import cn.anitabi.navigator.ui.search.SearchUiState

/** Pure decisions behind the home card; no Compose, so they are tested on the JVM. */

internal const val HOME_AREA_CHIP_LIMIT = 12
internal const val HOME_NEARBY_LIMIT = 3

/** About an hour by train. The nearest places of all may be a flight away, and that is not nearby. */
internal const val HOME_NEARBY_METERS = 50_000.0
internal const val HOME_RECENT_LIMIT = 5
internal const val HOME_CITY_LIMIT = 6

/** Ratio key for [cn.anitabi.navigator.ui.sheet.SheetRatios]. */
internal fun DiscoveryPanel.layerKind(): String = when (this) {
    DiscoveryPanel.Overview -> "home"
    DiscoveryPanel.Search -> "search"
    is DiscoveryPanel.Subject -> "work"
    is DiscoveryPanel.RemoteWork -> "remote"
    is DiscoveryPanel.Point -> "point"
    DiscoveryPanel.Overlap -> "overlap"
    DiscoveryPanel.Trip -> "trip"
    DiscoveryPanel.Trips -> "trips"
    DiscoveryPanel.Shown -> "shown"
}

/**
 * What to keep of a list that reports how far it is scrolled. The list knows the card's stage only
 * as it was last drawn, and a swipe that opens the card scrolls the list in the same moment: the
 * stage kept so far counts, or the report would close the card again.
 */
internal fun DiscoveryPanelState.withListPosition(key: String, reported: PanelPresentation): PanelPresentation =
    reported.copy(detent = presentations[key]?.detent ?: reported.detent)

/**
 * Whether the card itself says how many places are in the trip. A pill on the map does that, until
 * a card opened to its full height covers it. The cards about trips have the number anyway.
 */
internal fun showsTripRow(panel: DiscoveryPanelState, wide: Boolean): Boolean =
    !wide && panel.presentation.detent == PanelDetent.EXPANDED &&
        panel.current != DiscoveryPanel.Trip && panel.current != DiscoveryPanel.Trips

/**
 * Whether the card is tucked away when the map is dragged, as in other map apps. One that stands
 * beside the map is not in the way, and would be found folded once the phone is turned back.
 */
internal fun makesWayForDrag(panel: DiscoveryPanelState, wide: Boolean): Boolean =
    !wide && panel.presentation.detent == PanelDetent.HALF

/**
 * Whether Back lowers the card instead of leaving the app. The first card has nothing to go back
 * to, but at its full height it covers the map, and that is what people want to see again.
 */
internal fun isLoweredByBack(panel: DiscoveryPanelState, wide: Boolean): Boolean =
    !wide && !panel.canGoBack && panel.presentation.detent == PanelDetent.EXPANDED

internal data class AreaWork(val subject: DiscoverySubject, val count: Int)

/** Works with points in the current view, most points first. */
internal fun areaWorks(
    visibleIds: Set<String>,
    pointsById: Map<String, DiscoveryPoint>,
    subjects: Map<Long, DiscoverySubject>,
    limit: Int = HOME_AREA_CHIP_LIMIT,
): List<AreaWork> = visibleIds.mapNotNull(pointsById::get)
    .groupingBy { it.subjectId }.eachCount()
    .mapNotNull { (id, count) -> subjects[id]?.let { AreaWork(it, count) } }
    .sortedWith(compareByDescending<AreaWork> { it.count }.thenBy { it.subject.id })
    .take(limit)

/** The rows of the card that chooses the works on the map; no work is in two of the groups. */
internal data class ShownRows(
    val pinned: List<DiscoverySubject> = emptyList(),
    val area: List<DiscoverySubject> = emptyList(),
    val recent: List<DiscoverySubject> = emptyList(),
) {
    val isEmpty: Boolean get() = pinned.isEmpty() && area.isEmpty() && recent.isEmpty()
}

/**
 * The pinned works, then those around the middle of the map, then the ones opened last. It looks
 * at all places, not at those drawn: with a work pinned the others are off the map, and they are
 * what someone comes here to add.
 */
internal fun shownRows(discovery: DiscoveryUiState, subjects: Map<Long, DiscoverySubject>): ShownRows {
    val pinned = discovery.pinnedSubjectIds.mapNotNull(subjects::get)
    val bounds = discovery.camera?.let(::boundsAround)
    val near = if (bounds == null) emptySet() else
        discovery.mapPoints.filter { bounds.contains(it.coordinate) }.mapTo(HashSet()) { it.id }
    val area = areaWorks(near, discovery.pointsById, subjects).map { it.subject } - pinned.toSet()
    val recent = recentWorks(discovery.recentSubjectIds, subjects, RECENT_SUBJECT_LIMIT) - pinned.toSet() - area.toSet()
    return ShownRows(pinned, area, recent)
}

internal data class HomeCity(val name: String, val workCount: Int, val pointIds: Set<String>) {
    fun toDiscoveryCity() = DiscoveryCity(name, pointIds, workCount)
}

/**
 * Cities named by the works themselves, most works first. Names that are equal once they are
 * [fold]ed are one city written in several ways, shown under the name that most works give it.
 */
internal fun homeCities(
    subjects: List<DiscoverySubject>,
    limit: Int = HOME_CITY_LIMIT,
    fold: (String) -> String = { it },
): List<HomeCity> =
    subjects.filter { !it.city.isNullOrBlank() && it.pointIds.isNotEmpty() }
        .groupBy { fold(it.city!!.trim()) }
        .map { (_, works) ->
            val name = works.groupingBy { it.city!!.trim() }.eachCount().maxBy { it.value }.key
            HomeCity(name, works.size, works.flatMapTo(linkedSetOf()) { it.pointIds })
        }
        .sortedWith(compareByDescending<HomeCity> { it.workCount }.thenBy { it.name })
        .take(limit)

/** Most recently opened first, unknown ids dropped. */
internal fun recentWorks(ids: List<Long>, subjects: Map<Long, DiscoverySubject>, limit: Int = HOME_RECENT_LIMIT): List<DiscoverySubject> =
    ids.distinct().mapNotNull(subjects::get).take(limit)

/** Moves [id] to the front and keeps at most [limit] entries. */
internal fun pushRecent(ids: List<Long>, id: Long, limit: Int = RECENT_SUBJECT_LIMIT): List<Long> =
    (listOf(id) + ids.filter { it != id }).take(limit)

internal const val RECENT_SUBJECT_LIMIT = 8

/** One work's selected spots inside the trip card. */
internal data class TripGroup(val anime: Anime, val points: List<TripPoint>) {
    val subjectId: Long get() = anime.subjectId
    val title: String get() = anime.nameCn ?: anime.name
}

/**
 * [id] is the scoped selection id, the same string as the map's point id. [shot] tells the shots of
 * one place apart, which all have its name; it is known of the places on the map only.
 */
internal data class TripPoint(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val coordinate: GeoPoint,
    val shot: String? = null,
)

/** Selected spots grouped by work, in the order the works were added. */
internal fun tripGroups(selection: SearchUiState, onMap: Map<String, DiscoveryPoint>): List<TripGroup> {
    val namesakes = namesakesAmong(selection.selectedPointIds.mapNotNull(onMap::get))
    return selection.selectedAnimeData.values.mapNotNull { data ->
        val prefix = "${data.anime.subjectId}::"
        val points = data.points.mapNotNull { point ->
            val id = prefix + point.id
            if (id !in selection.selectedPointIds) null
            else TripPoint(id, point.name, point.imageUrl, point.coordinate, onMap[id]?.let { shotLine(it, namesakes) })
        }
        if (points.isEmpty()) null else TripGroup(data.anime, points)
    }
}

internal data class TripCheck(val count: Int, val mixedRegions: Boolean) {
    val canPlan: Boolean get() = count >= 1 && !mixedRegions
}

/**
 * A route stays on one map. Spots that resolve to different maps, or that can
 * not be placed at all next to placed ones, can not share one route.
 */
internal fun tripCheck(points: List<TripPoint>, classify: (GeoPoint) -> TerritoryRegion?): TripCheck {
    val providers: Set<MapProvider?> = points.mapTo(hashSetOf()) { classify(it.coordinate)?.mapProvider }
    return TripCheck(points.size, mixedRegions = providers.size > 1)
}

/** Episode as a number when the data has a plain number, for "EP03" badges and sorting. */
internal fun episodeNumber(episode: String?): Int? = episode?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

/** Group heading key and its spots, in data order; episode mode sorts by episode then time. */
internal fun subjectGroups(points: List<DiscoveryPoint>, byEpisode: Boolean, ungrouped: String, episodeLabel: (Int) -> String): List<Pair<String, List<DiscoveryPoint>>> {
    if (!byEpisode) return points.groupBy { it.groupName?.takeIf(String::isNotBlank) ?: ungrouped }.toList()
    val sorted = points.sortedWith(compareBy<DiscoveryPoint>({ episodeNumber(it.episode) ?: Int.MAX_VALUE }, { it.timecodeSeconds ?: Double.MAX_VALUE }))
    return sorted.groupBy { point -> episodeNumber(point.episode)?.let(episodeLabel) ?: point.episode?.takeIf(String::isNotBlank) ?: ungrouped }.toList()
}

internal fun hasEpisodes(points: List<DiscoveryPoint>): Boolean = points.any { !it.episode.isNullOrBlank() }

/** Spots of one work not yet in the trip, ready for one selection update. */
internal fun unselectedPoints(points: List<PilgrimagePoint>, subjectId: Long, selected: Set<String>): List<PilgrimagePoint> =
    points.filter { "$subjectId::${it.id}" !in selected }

/** What of one work is in the trip, also places the public data has dropped since they were chosen. */
internal fun chosenPointIds(subjectId: Long, selected: Set<String>): Set<String> {
    val prefix = "$subjectId::"
    return selected.filterTo(linkedSetOf()) { it.startsWith(prefix) }
}

/**
 * What the home card says about the spot data, in one line at most. [OFFLINE] is an update that got
 * no answer, which may be the network's fault; [STALE] one that got an answer but no new places;
 * [INCOMPLETE] one that ended without the names of some places, though nothing is wrong any more.
 */
internal enum class HomeDataStatus { LOADING, FAILED, OFFLINE, PARTIAL, INCOMPLETE, STALE, READY }

internal fun homeDataStatus(data: DiscoveryState): HomeDataStatus = when {
    !data.indexAvailable -> if (!data.initialized || data.refreshing) HomeDataStatus.LOADING else HomeDataStatus.FAILED
    data.error == DiscoveryError.NETWORK -> HomeDataStatus.OFFLINE
    // Away from the screen the update waits, and goes on as soon as the user is back.
    !data.detailsCurrent && (data.refreshing || data.paused || data.loadingSubjectIds.isNotEmpty()) -> HomeDataStatus.PARTIAL
    // The places are up to date also when the phone could not keep them for the next start.
    data.error != null && data.error != DiscoveryError.CACHE -> HomeDataStatus.STALE
    data.snapshot?.endVersionVerified == false -> HomeDataStatus.INCOMPLETE
    else -> HomeDataStatus.READY
}

/**
 * Whether the names and pictures of a work can still come by themselves: they are asked for, or the
 * update that brings those of every work is under way. Turning the phone ends the first of these for
 * good, while the other begins once more.
 */
internal fun DiscoveryState.isLoadingDetailsOf(subjectId: Long): Boolean =
    subjectId in loadingSubjectIds || refreshing || paused

/** What the home card can tell about the places around the user. */
internal sealed interface HomeNearby {
    /** There is no position, and nobody is asking for one right now. */
    data object Off : HomeNearby

    /** The position or the distances to the places are still on their way. */
    data object Looking : HomeNearby

    data object None : HomeNearby

    data class Found(val entries: List<DiscoveryNearbyEntry>) : HomeNearby
}

/** Null while there are no places to look among; the card then says that they are loading or did not load. */
internal fun homeNearby(discovery: DiscoveryUiState): HomeNearby? {
    if (!discovery.data.indexAvailable) return null
    if (discovery.location == null) return if (discovery.locating) HomeNearby.Looking else HomeNearby.Off
    val measured = discovery.shownNearby ?: return HomeNearby.Looking
    // The nearest come first.
    val near = measured.entries.asSequence().takeWhile { it.distanceMeters <= HOME_NEARBY_METERS }.take(HOME_NEARBY_LIMIT).toList()
    return if (near.isEmpty()) HomeNearby.None else HomeNearby.Found(near)
}

/**
 * The trip being navigated, until it is completed or ended; shown as the "continue" row. A trip
 * stopped with "结束" is left out: it stays in 我的行程, where it can be continued. A paused one and
 * one with a message to read keep the row, because their own card is the way on.
 */
fun ongoingTrip(navigation: NavigationRuntimeState): OngoingTrip? {
    val plan = navigation.plan ?: return null
    if (navigation.progress?.isOver == true) return null
    if (isStoppedByUser(navigation)) return null
    val isPaused = navigation.progress?.isPaused == true
    val isUnderWay = navigation.isInHand || navigation.isRerouting || isPaused
    return OngoingTrip(
        tourId = plan.id,
        title = plan.schedule?.title ?: plan.anime.nameCn ?: plan.anime.name,
        done = plan.reachedCount(navigation.progress),
        total = plan.selectedPoints.size,
        isUnderWay = isUnderWay,
        isPaused = isPaused,
        // Asked of the trip as it is stored, so that the list of trips calls it the same.
        isUnstarted = !isUnderWay && StoredTourV2.from(plan, navigation.progress).isUnstarted,
    )
}

/** What [trip] is at and how far it got, for the line under its name. */
internal fun ongoingStatus(trip: OngoingTrip): String {
    val progress = TripsCopy.progress(trip.done, trip.total)
    return when {
        trip.isPaused -> "${HomeCopy.PAUSED} · $progress"
        trip.isUnderWay -> "${HomeCopy.ONGOING} · $progress"
        trip.isUnstarted -> "${TripsCopy.READY} · ${CommonCopy.points(trip.total)}"
        else -> "${TripsCopy.UNFINISHED} · $progress"
    }
}

/** The saved [trips] without the one under way, which has its own row above: a second one looks like another trip. */
internal fun tripsBelow(ongoing: OngoingTrip?, trips: List<TripRecord>): List<TripRecord> {
    val underWayId = ongoing?.takeIf { it.isUnderWay }?.tourId ?: return trips
    return trips.filter { it.tour.storedTour.id != underWayId }
}

private fun isStoppedByUser(navigation: NavigationRuntimeState): Boolean =
    navigation.progress?.isPaused == false &&
        !navigation.isRunning &&
        !navigation.isPreparing &&
        !navigation.isRerouting &&
        navigation.errorMessage == null
