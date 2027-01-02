package cn.anitabi.navigator.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.region.localZoneOf
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.images.withMissingAnitabiImage
import cn.anitabi.navigator.data.network.bangumi.BangumiApi
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.data.repository.PilgrimageRepository
import cn.anitabi.navigator.data.repository.PilgrimageWarning
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import cn.anitabi.navigator.data.repository.mergePilgrimageData
import cn.anitabi.navigator.data.repository.scopedPilgrimagePointId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import cn.anitabi.navigator.ui.copy.DraftCopy

class SearchViewModel(
    private val bangumiApi: BangumiApi,
    private val pilgrimageRepository: PilgrimageRepository,
    private val draftRepository: PlannerDraftRepository? = null,
    /** Tells whose clock the chosen places keep; without it a draft keeps the zone it has. */
    private val classify: ((GeoPoint) -> TerritoryRegion?)? = null,
    /** Tells a phone without a network from a Bangumi that does not answer. */
    private val isOffline: () -> Boolean = { false },
) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = mutableState.asStateFlow()
    private var searchJob: Job? = null

    init {
        draftRepository?.let { drafts ->
            viewModelScope.launch {
                drafts.state.collect { saved ->
                    if (!saved.initialized) return@collect
                    val draft = saved.draft
                    mutableState.update { current ->
                        val error = if (saved.problem == PlannerDraftProblem.WRITE_FAILED) {
                            DraftCopy.SELECTION_SAVE_FAILED
                        } else current.errorMessage
                        if (draft == null) current.withoutPlaces().copy(
                            errorMessage = error,
                            bulkChanges = if (current.selectedPointIds.isEmpty()) current.bulkChanges else emptyMap(),
                        )
                        else {
                            val restored = draft.toSearchSelection()
                            val data = restored.animeData.mapValues { (id, selected) ->
                                mergeLoadedSubject(selected, current.selectedAnimeData[id] ?: selected)
                            }
                            current.copy(
                                draftId = draft.draftId,
                                selectedAnimeData = data,
                                selectedPointIds = restored.selectedPointIds,
                                bulkChanges = if (current.draftId != draft.draftId &&
                                    (current.draftId != null || current.bulkChanges.isEmpty())) {
                                    restored.undoHistory(draft)
                                } else current.bulkChanges.withoutTouched(current.selectedPointIds.changedFrom(restored.selectedPointIds)),
                                manualOriginName = draft.manualOrigin?.name,
                                linkedRoute = draft.schedule != null || draft.sourceTourId != null || draft.generatedTourId != null,
                                errorMessage = error,
                            )
                        }
                    }
                }
            }
        }
    }

    /** The search is opened anew: nothing is typed yet, and nobody waits for an answer to the last text. */
    fun startSearch() {
        searchJob?.cancel()
        mutableState.update { it.copy(query = "", bangumi = null, searchOpening = UUID.randomUUID().toString()) }
    }

    fun updateQuery(query: String) {
        mutableState.update { it.copy(query = query) }
    }

    /** What the user was told is read; a later failure is told again. */
    fun clearMessage() {
        mutableState.update { it.copy(errorMessage = null) }
    }

    /** Asks Bangumi for what is typed. The answer belongs to that text, whatever is typed meanwhile. */
    fun search() {
        val keyword = state.value.query.trim()
        if (keyword.isEmpty() || state.value.bangumi == BangumiSearch(keyword)) return
        searchJob?.cancel()
        mutableState.update { it.copy(bangumi = BangumiSearch(keyword)) }
        searchJob = viewModelScope.launch {
            val answer = try {
                BangumiSearch(keyword, BangumiStatus.ANSWERED, bangumiApi.searchAnime(keyword).distinctBy(Anime::subjectId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BangumiSearch(keyword, if (isOffline()) BangumiStatus.OFFLINE else BangumiStatus.FAILED)
            }
            mutableState.update { it.copy(bangumi = answer) }
        }
    }

    /**
     * Loads a Bangumi work's spots for a list-only card. It never changes the
     * selection; adding a spot goes through [toggleDiscoveryPoint] as usual.
     */
    fun openRemoteWork(anime: Anime, retry: Boolean = false) {
        val current = state.value.remoteWorks[anime.subjectId]
        if (current?.loading == true) return
        val previous = current?.data
        if (!retry && previous != null && PilgrimageWarning.PARTIAL_DATA !in previous.warnings) return
        // What is known stays on screen meanwhile.
        val shown = previous?.takeIf { it.points.isNotEmpty() }
        mutableState.update { it.copy(remoteWorks = it.remoteWorks + (anime.subjectId to RemoteWork(anime, data = shown, loading = true))) }
        viewModelScope.launch {
            val result = try {
                RemoteWork(anime, data = pilgrimageRepository.load(anime.subjectId, shown))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiException.NotFound) {
                // The place service does not know a work nobody has added a place to.
                RemoteWork(anime, data = PilgrimageData(anime, points = emptyList(), expectedPointCount = 0))
            } catch (_: Exception) {
                RemoteWork(anime, failed = true)
            }
            mutableState.update { it.copy(remoteWorks = it.remoteWorks + (anime.subjectId to result)) }
        }
    }

    fun togglePoint(pointId: String) {
        mutableState.update { current ->
            val selected = current.selectedPointIds
            current.copy(
                selectedPointIds = if (pointId in selected) selected - pointId else selected + pointId,
                bulkChanges = current.bulkChanges.withoutTouched(setOf(pointId)),
                errorMessage = null,
            )
        }
        persistSelection()
    }

    fun clearSelection() {
        mutableState.update { it.withoutPlaces().copy(errorMessage = null) }
        draftRepository?.clear()
    }

    /** Discovery supplies raw point IDs; the shared selection owns a coordinate snapshot. */
    fun selectDiscoveryPoints(anime: Anime, points: List<PilgrimagePoint>) {
        val touched = points.mapTo(hashSetOf()) { scopedPilgrimagePointId(anime.subjectId, it.id) }
        mutableState.update { current ->
            current.withDiscoveryPoints(anime, points).copy(bulkChanges = current.bulkChanges.withoutTouched(touched))
        }
        persistSelection()
    }

    fun addSelections(items: List<Pair<Anime, PilgrimagePoint>>) {
        mutableState.update { current ->
            items.groupBy { it.first.subjectId }.values.fold(current) { updated, group ->
                val anime = group.first().first
                val missing = group.map { it.second }.distinctBy { it.id }
                    .filterNot { scopedPilgrimagePointId(anime.subjectId, it.id) in updated.selectedPointIds }
                if (missing.isEmpty()) updated else updated.withDiscoveryPoints(anime, missing).copy(
                    bulkChanges = updated.bulkChanges.record(BulkChange(anime, missing, added = true)),
                )
            }
        }
        persistSelection()
    }

    fun removeSelections(pointIds: Set<String>) {
        mutableState.update { it.copy(
            selectedPointIds = it.selectedPointIds - pointIds,
            bulkChanges = it.bulkChanges.withoutTouched(pointIds), errorMessage = null,
        ) }
        persistSelection()
    }

    fun removeWork(id: Long): Int {
        val current = state.value
        val work = current.selectedAnimeData[id] ?: return 0
        val removed = work.points.filter { scopedPilgrimagePointId(id, it.id) in current.selectedPointIds }
        if (removed.isEmpty()) return 0
        val change = BulkChange(work.anime, removed, added = false)
        mutableState.value = current.copy(
            selectedPointIds = current.selectedPointIds - change.ids,
            bulkChanges = current.bulkChanges.record(change), errorMessage = null,
        )
        persistSelection()
        return removed.size
    }

    fun undoWork(id: Long): Int {
        val current = state.value
        val history = current.bulkChanges[id] ?: return 0
        val change = history.lastOrNull() ?: return 0
        val restored = if (change.added) current.copy(selectedPointIds = current.selectedPointIds - change.ids)
            else current.withDiscoveryPoints(change.anime, change.points)
        val earlier = if (history.size == 1) restored.bulkChanges - id else restored.bulkChanges + (id to history.dropLast(1))
        mutableState.value = restored.copy(bulkChanges = earlier, errorMessage = null)
        persistSelection()
        return change.points.size
    }

    fun toggleDiscoveryPoint(anime: Anime, point: PilgrimagePoint) {
        val scopedId = "${anime.subjectId}::${point.id}"
        if (scopedId in state.value.selectedPointIds) togglePoint(scopedId)
        else selectDiscoveryPoints(anime, listOf(point))
    }

    fun openNavigation() {
        mutableState.update { it.copy(hiddenNavigationTourId = null) }
    }

    fun closeNavigation(tourId: String?) {
        mutableState.update { it.copy(hiddenNavigationTourId = tourId) }
    }

    /**
     * The draft to plan with, or null when no place is chosen. A draft that could not be stored
     * is still in memory and still planned; [SearchUiState.errorMessage] says that it was not kept.
     */
    suspend fun preparePlanner(): String? {
        val drafts = draftRepository ?: return null
        val id = persistSelection() ?: return null
        drafts.flush(id)
        // The last place may have been taken away while they were stored.
        return id.takeIf { it == drafts.state.value.draft?.draftId }
    }

    private fun persistSelection(): String? {
        val drafts = draftRepository ?: return null
        val current = state.value
        val chosen = current.worksWithChosenPoints()
        val combined = mergePilgrimageData(chosen) ?: run { drafts.clear(); return null }
        val works = chosen.map(PilgrimageData::anime)
        val places = combined.points.filter { it.id in current.selectedPointIds }
        val zone = classify?.let { region -> localZoneOf(places.map { it.coordinate }, region) ?: ZoneId.systemDefault() }
        val previous = drafts.state.value.draft
        val initial = when {
            previous == null -> newDraft(works, combined.anime, places, zone ?: ZoneId.systemDefault())
            previous.sourceTourId != null -> previous.asNewTrip()
            else -> previous
        }
        // A trip walked before may name its places otherwise. With nothing changed here its route is still the route.
        val isUnchanged = initial === previous && initial.hasPlaces(places)
        val chosenAnew = if (isUnchanged) initial else initial.withPlaces(works, combined.anime, places)
        // The date and time stay as typed: they are read on the clock of the places.
        val draft = chosenAnew.copy(
            transitZoneId = zone?.id ?: initial.transitZoneId,
            addedBatches = current.bulkChanges.mapValues { (_, history) ->
                history.takeLastWhile { it.added }.map { batch -> batch.points.map(PilgrimagePoint::id) }
            }.filterValues { it.isNotEmpty() },
        )
        if (draft != previous) drafts.replace(draft)
        mutableState.update { it.copy(draftId = draft.draftId) }
        return draft.draftId
    }

    private fun newDraft(works: List<Anime>, shown: Anime, points: List<PilgrimagePoint>, zone: ZoneId): PlannerDraft {
        val now = ZonedDateTime.now(zone).withSecond(0).withNano(0)
        return PlannerDraft(
            draftId = UUID.randomUUID().toString(),
            selectedAnimes = works,
            displayAnime = shown,
            selectedPoints = points,
            transitDate = now.toLocalDate().toString(),
            transitTime = now.toLocalTime().toString(),
            transitZoneId = zone.id,
        )
    }

    class Factory(
        private val bangumiApi: BangumiApi,
        private val pilgrimageRepository: PilgrimageRepository,
        private val draftRepository: PlannerDraftRepository,
        private val classify: (GeoPoint) -> TerritoryRegion?,
        private val isOffline: () -> Boolean,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SearchViewModel(bangumiApi, pilgrimageRepository, draftRepository, classify, isOffline) as T
        }
    }
}

internal fun mergeLoadedSubject(existing: PilgrimageData?, loaded: PilgrimageData): PilgrimageData {
    if (existing == null) return loaded
    val points = loaded.points.associateBy(PilgrimagePoint::id).toMutableMap()
    existing.points.forEach { point -> points[point.id] = point.withMissingAnitabiImage(points[point.id]?.imageUrl) }
    return loaded.copy(points = points.values.toList(), expectedPointCount = maxOf(loaded.expectedPointCount, points.size))
}

internal fun SearchUiState.withDiscoveryPoints(anime: Anime, points: List<PilgrimagePoint>): SearchUiState {
    val existing = selectedAnimeData[anime.subjectId]
    val combined = existing?.points.orEmpty().associateBy(PilgrimagePoint::id).toMutableMap()
    points.forEach { point ->
        if ("${anime.subjectId}::${point.id}" !in selectedPointIds || point.id !in combined) {
            combined[point.id] = point
        } else {
            combined[point.id] = combined.getValue(point.id).withMissingAnitabiImage(point.imageUrl)
        }
    }
    val data = PilgrimageData(
        anime = existing?.anime ?: anime,
        points = combined.values.toList(),
        expectedPointCount = maxOf(existing?.expectedPointCount ?: 0, combined.size),
        warnings = existing?.warnings.orEmpty(),
    )
    return copy(
        selectedAnimeData = selectedAnimeData + (anime.subjectId to data),
        selectedPointIds = selectedPointIds + points.map { "${anime.subjectId}::${it.id}" },
        errorMessage = null,
    )
}

internal data class RestoredSearchSelection(
    val animeData: Map<Long, PilgrimageData>,
    val selectedPointIds: Set<String>,
)

private fun PlannerDraft.toSearchSelection(): RestoredSearchSelection {
    val data = selectedAnimes.associate { anime ->
        val prefix = "${anime.subjectId}::"
        val points = selectedPoints.mapNotNull { point ->
            val scopedId = scopedPointId(point.id)?.takeIf { it.startsWith(prefix) } ?: return@mapNotNull null
            point.copy(id = scopedId.removePrefix(prefix), name = point.name.removePrefix("《${anime.nameCn ?: anime.name}》· "))
        }
        anime.subjectId to PilgrimageData(anime, points, points.size)
    }
    return RestoredSearchSelection(data, selectedPoints.mapNotNullTo(linkedSetOf()) { scopedPointId(it.id) })
}

internal fun restoreSearchSelection(
    stored: StoredTourV2,
    cached: List<PilgrimageData>,
): RestoredSearchSelection? {
    val selectedAnimeIds = stored.selectedAnimes.mapTo(linkedSetOf(), Anime::subjectId)
    if (selectedAnimeIds.isEmpty()) return null
    val cachedById = cached.associateBy { it.anime.subjectId }
    val animeData = stored.selectedAnimes.associate { anime ->
        val cache = cachedById[anime.subjectId]
        val prefix = "${anime.subjectId}::"
        val savedPoints = stored.selectedPoints.mapNotNull { point ->
            val rawId = when {
                point.id.startsWith(prefix) -> point.id.removePrefix(prefix)
                selectedAnimeIds.size == 1 && "::" !in point.id -> point.id
                else -> return@mapNotNull null
            }
            point.copy(id = rawId, name = point.name.removePrefix("《${anime.nameCn ?: anime.name}》· "))
        }
        // User-owned coordinates win over refreshed public cache, including missing source points.
        val points = cache?.points.orEmpty().associateBy(PilgrimagePoint::id).toMutableMap()
        savedPoints.forEach { point -> points[point.id] = point.withMissingAnitabiImage(points[point.id]?.imageUrl) }
        anime.subjectId to PilgrimageData(anime, points.values.toList(), maxOf(cache?.expectedPointCount ?: 0, points.size), cache?.warnings.orEmpty())
    }
    val availablePointIds = mergePilgrimageData(animeData.values)
        ?.points
        .orEmpty()
        .mapTo(mutableSetOf(), PilgrimagePoint::id)
    val storedPointIds = stored.selectedPoints.mapNotNullTo(mutableSetOf()) { point ->
        if ("::" in point.id) point.id else stored.selectedAnimes.singleOrNull()?.let { "${it.subjectId}::${point.id}" }
    }
    return RestoredSearchSelection(
        animeData = animeData,
        selectedPointIds = storedPointIds.intersect(availablePointIds),
    )
}

/** Keep the original raw point snapshots even when removing the final work clears the draft. */
data class BulkChange(val anime: Anime, val points: List<PilgrimagePoint>, val added: Boolean) {
    internal val ids get() = points.mapTo(hashSetOf()) { scopedPilgrimagePointId(anime.subjectId, it.id) }
}

private fun Set<String>.changedFrom(other: Set<String>) =
    if (this == other) emptySet() else (this - other) + (other - this)

private fun Map<Long, List<BulkChange>>.record(change: BulkChange): Map<Long, List<BulkChange>> {
    val id = change.anime.subjectId
    return this + (id to (get(id).orEmpty() + change))
}

private fun Map<Long, List<BulkChange>>.withoutTouched(ids: Set<String>): Map<Long, List<BulkChange>> {
    if (ids.isEmpty() || isEmpty()) return this
    return mapValues { (work, history) ->
        history.mapNotNull { change ->
            val untouched = change.points.filterNot { scopedPilgrimagePointId(work, it.id) in ids }
            if (untouched.isEmpty()) null else change.copy(points = untouched)
        }
    }.filterValues { it.isNotEmpty() }
}

// Restore only additions still backed by the draft. Never keep deleted places in storage just for undo.
private fun RestoredSearchSelection.undoHistory(draft: PlannerDraft): Map<Long, List<BulkChange>> =
    draft.addedBatches.mapValues { (id, batches) ->
        val work = animeData[id] ?: return@mapValues emptyList()
        val available = work.points.associateBy(PilgrimagePoint::id).toMutableMap()
        batches.mapNotNull { rawIds ->
            val points = rawIds.mapNotNull(available::remove)
            if (points.isEmpty()) null else BulkChange(work.anime, points, added = true)
        }
    }.filterValues { it.isNotEmpty() }

data class SearchUiState(
    val draftId: String? = null,
    val query: String = "",
    /** Tells one opening of the search from the next. Null until it is opened, also after a restart of the app. */
    val searchOpening: String? = null,
    /** The last question to Bangumi; the places come from the device. */
    val bangumi: BangumiSearch? = null,
    val selectedAnimeData: Map<Long, PilgrimageData> = emptyMap(),
    val selectedPointIds: Set<String> = emptySet(),
    val hiddenNavigationTourId: String? = null,
    /** What went wrong with the chosen places, told once at the top of the home screen. */
    val errorMessage: String? = null,
    /** Bangumi works opened as list-only cards; not part of the selection. */
    val remoteWorks: Map<Long, RemoteWork> = emptyMap(),
    val bulkChanges: Map<Long, List<BulkChange>> = emptyMap(),
    val linkedRoute: Boolean = false,
    val manualOriginName: String? = null,
) {
    // Custom stops use the journal's reserved subject, including drafts made by earlier versions.
    val personalCount: Int = selectedPointIds.count { it.startsWith("-1::") }

    val combinedPilgrimageData: PilgrimageData?
        get() = mergePilgrimageData(selectedAnimeData.values)

    internal fun withoutPlaces(): SearchUiState =
        copy(draftId = null, linkedRoute = false, manualOriginName = null, selectedAnimeData = emptyMap(), selectedPointIds = emptySet(), bulkChanges = emptyMap())

    /** A work whose last place was taken out again is no longer part of the trip. */
    internal fun worksWithChosenPoints(): List<PilgrimageData> = selectedAnimeData.values.filter { data ->
        data.points.any { scopedPilgrimagePointId(data.anime.subjectId, it.id) in selectedPointIds }
    }
}

/** What Bangumi was asked for and how far it got. It says nothing about any other text than [query]. */
data class BangumiSearch(
    val query: String,
    val status: BangumiStatus = BangumiStatus.ASKING,
    val works: List<Anime> = emptyList(),
)

enum class BangumiStatus { ASKING, ANSWERED, FAILED, OFFLINE }

/** A Bangumi work shown as a list-only card. */
data class RemoteWork(
    val anime: Anime,
    val data: PilgrimageData? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
)
