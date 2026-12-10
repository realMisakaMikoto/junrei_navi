package cn.anitabi.navigator.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.PlannerDraft
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.images.withMissingAnitabiImage
import cn.anitabi.navigator.data.network.bangumi.BangumiApi
import cn.anitabi.navigator.data.repository.PilgrimageData
import cn.anitabi.navigator.data.repository.PilgrimageRepository
import cn.anitabi.navigator.data.repository.PlannerDraftRepository
import cn.anitabi.navigator.data.repository.PlannerDraftProblem
import java.time.ZonedDateTime
import java.util.UUID
import cn.anitabi.navigator.data.repository.mergePilgrimageData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SearchViewModel(
    private val bangumiApi: BangumiApi,
    private val pilgrimageRepository: PilgrimageRepository,
    private val draftRepository: PlannerDraftRepository? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = mutableState.asStateFlow()
    private val animeLoads = mutableMapOf<Long, Job>()
    private var searchJob: Job? = null

    init {
        draftRepository?.let { drafts ->
            viewModelScope.launch {
                drafts.state.collect { saved ->
                    if (!saved.initialized) return@collect
                    val draft = saved.draft
                    mutableState.update { current ->
                        val error = if (saved.problem == PlannerDraftProblem.WRITE_FAILED) {
                            "草稿修改未能保存，请检查设备存储后重试；离开应用前请再次操作"
                        } else current.errorMessage
                        if (draft == null) current.copy(draftId = null, selectedPointIds = emptySet(), errorMessage = error)
                        else {
                            val restored = draft.toSearchSelection()
                            val data = restored.animeData.mapValues { (id, selected) ->
                                mergeLoadedSubject(selected, current.selectedAnimeData[id] ?: selected)
                            }
                            current.copy(
                                draftId = draft.draftId,
                                selectedAnimeData = data,
                                selectedPointIds = restored.selectedPointIds,
                                errorMessage = error,
                            )
                        }
                    }
                }
            }
        }
    }

    fun updateQuery(query: String) {
        mutableState.update { it.copy(query = query, errorMessage = null) }
    }

    fun search() {
        val keyword = state.value.query.trim()
        if (keyword.isEmpty()) {
            mutableState.update { it.copy(errorMessage = "请输入动漫名称") }
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            mutableState.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching { bangumiApi.searchAnime(keyword) }
                .onSuccess { results ->
                    mutableState.update {
                        it.copy(searchResults = results, bangumiQuery = keyword, isLoading = false)
                    }
                }
                .onFailure(::handleFailure)
        }
    }

    fun toggleAnime(anime: Anime) {
        val current = state.value
        if (anime.subjectId in current.selectedAnimeData) {
            animeLoads.remove(anime.subjectId)?.cancel()
            mutableState.update { value ->
                val remainingData = value.selectedAnimeData - anime.subjectId
                val remainingPointIds = mergePilgrimageData(remainingData.values)
                    ?.points
                    .orEmpty()
                    .mapTo(mutableSetOf(), PilgrimagePoint::id)
                value.copy(
                    selectedAnimeData = remainingData,
                    selectedPointIds = value.selectedPointIds.intersect(remainingPointIds),
                    loadingAnimeIds = value.loadingAnimeIds - anime.subjectId,
                    errorMessage = null,
                )
            }
            persistSelection()
            return
        }
        if (anime.subjectId in current.loadingAnimeIds) return
        animeLoads[anime.subjectId] = viewModelScope.launch {
            mutableState.update {
                it.copy(loadingAnimeIds = it.loadingAnimeIds + anime.subjectId, errorMessage = null)
            }
            runCatching { pilgrimageRepository.load(anime.subjectId) }
                .onSuccess { data ->
                    mutableState.update {
                        it.copy(
                            selectedAnimeData = it.selectedAnimeData + (anime.subjectId to mergeLoadedSubject(it.selectedAnimeData[anime.subjectId], data)),
                            loadingAnimeIds = it.loadingAnimeIds - anime.subjectId,
                        )
                    }
                    persistSelection()
                }
                .onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    mutableState.update { it.copy(loadingAnimeIds = it.loadingAnimeIds - anime.subjectId) }
                    handleFailure(throwable)
                }
        }
    }

    /**
     * Loads a Bangumi work's spots for a list-only card. It never changes the
     * selection; adding a spot goes through [toggleDiscoveryPoint] as usual.
     */
    fun openRemoteWork(anime: Anime, retry: Boolean = false) {
        val current = state.value.remoteWorks[anime.subjectId]
        if (current != null && (current.loading || current.data != null) && !retry) return
        if (current?.loading == true) return
        mutableState.update { it.copy(remoteWorks = it.remoteWorks + (anime.subjectId to RemoteWork(anime, loading = true))) }
        viewModelScope.launch {
            val result = try {
                RemoteWork(anime, data = pilgrimageRepository.load(anime.subjectId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                RemoteWork(anime, failed = true)
            }
            mutableState.update { it.copy(remoteWorks = it.remoteWorks + (anime.subjectId to result)) }
        }
    }

    fun openSelection() {
        mutableState.update { current ->
            if (current.selectedAnimeData.isEmpty()) {
                current.copy(errorMessage = "请至少选择一部动画")
            } else {
                current.copy(selectionOpen = true, showList = false, errorMessage = null)
            }
        }
    }

    fun backToResults() {
        mutableState.update { it.copy(selectionOpen = false, errorMessage = null) }
    }

    fun togglePoint(pointId: String) {
        mutableState.update { current ->
            val selected = current.selectedPointIds
            when {
                pointId in selected -> current.copy(selectedPointIds = selected - pointId, errorMessage = null)
                else -> current.copy(selectedPointIds = selected + pointId, errorMessage = null)
            }
        }
        persistSelection()
    }

    fun updateVisibleBounds(bounds: GeoBounds) {
        mutableState.update { it.copy(visibleBounds = bounds) }
    }

    fun selectVisiblePoints(displayedPointIds: Set<String>) {
        mutableState.update { current ->
            val visible = current.combinedPilgrimageData?.points.orEmpty()
                .filter { point ->
                    point.id in displayedPointIds && current.visibleBounds?.contains(point) == true
                }
                .map(PilgrimagePoint::id)
            current.copy(
                selectedPointIds = current.selectedPointIds + visible,
                errorMessage = null,
            )
        }
        persistSelection()
    }

    fun clearSelection() {
        mutableState.update { it.copy(selectedPointIds = emptySet(), errorMessage = null) }
        draftRepository?.clear()
    }

    /** Discovery supplies raw point IDs; the shared selection owns a coordinate snapshot. */
    fun selectDiscoveryPoints(anime: Anime, points: List<PilgrimagePoint>) {
        mutableState.update { current -> current.withDiscoveryPoints(anime, points) }
        persistSelection()
    }

    fun addSelections(items: List<Pair<Anime, PilgrimagePoint>>) {
        mutableState.update { current ->
            items.groupBy { it.first.subjectId }.values.fold(current) { updated, group ->
                updated.withDiscoveryPoints(group.first().first, group.map { it.second })
            }
        }
        persistSelection()
    }

    fun toggleDiscoveredAnime(data: PilgrimageData) {
        if (data.anime.subjectId in state.value.selectedAnimeData) {
            toggleAnime(data.anime)
            return
        }
        mutableState.update { current -> current.copy(
            selectedAnimeData = current.selectedAnimeData + (data.anime.subjectId to data),
            errorMessage = null,
        ) }
        persistSelection()
    }

    fun toggleDiscoveryPoint(anime: Anime, point: PilgrimagePoint) {
        val scopedId = "${anime.subjectId}::${point.id}"
        if (scopedId in state.value.selectedPointIds) togglePoint(scopedId)
        else selectDiscoveryPoints(anime, listOf(point))
    }

    fun setShowList(showList: Boolean) {
        mutableState.update { it.copy(showList = showList, errorMessage = null) }
    }

    fun selectMapProvider(provider: MapProvider) {
        mutableState.update {
            it.copy(
                selectedMapProvider = provider,
                showList = false,
                visibleBounds = null,
                errorMessage = null,
            )
        }
    }

    fun handleMapUnavailable(provider: MapProvider) {
        mutableState.update {
            it.copy(
                showList = true,
                visibleBounds = null,
                errorMessage = "${provider.searchMapLabel()}暂时无法加载，已切换为列表选点",
            )
        }
    }

    fun openPlanner() {
        mutableState.update { current ->
            if (current.selectedPointIds.size < 2) {
                current.copy(errorMessage = "至少选择 2 个巡礼点才能规划路线")
            } else {
                current.copy(plannerOpen = true, errorMessage = null)
            }
        }
    }

    fun closePlanner() {
        mutableState.update { it.copy(plannerOpen = false, errorMessage = null) }
    }

    fun openNavigation() {
        mutableState.update { it.copy(navigationOpen = true, hiddenNavigationTourId = null) }
    }

    fun closeNavigation(tourId: String?) {
        mutableState.update {
            it.copy(navigationOpen = false, hiddenNavigationTourId = tourId)
        }
    }

    fun openAbout() {
        mutableState.update { it.copy(aboutOpen = true) }
    }

    fun closeAbout() {
        mutableState.update { it.copy(aboutOpen = false) }
    }

    suspend fun preparePlanner(): String? {
        val drafts = draftRepository ?: return null
        if (state.value.selectedPointIds.size < 2) {
            mutableState.update { it.copy(errorMessage = "至少选择 2 个巡礼点才能规划路线") }
            return null
        }
        val id = persistSelection() ?: return null
        if (!drafts.flush(id)) {
            mutableState.update { it.copy(errorMessage = "草稿未能保存，请检查设备存储后重试") }
            return null
        }
        return id
    }

    private fun persistSelection(): String? {
        val drafts = draftRepository ?: return null
        val current = state.value
        val combined = current.combinedPilgrimageData ?: run { drafts.clear(); return null }
        val points = combined.points.filter { it.id in current.selectedPointIds }
        val previous = drafts.state.value.draft?.takeIf { it.sourceTourId == null }
        val now = ZonedDateTime.now().withSecond(0).withNano(0)
        val initial = previous ?: PlannerDraft(
            draftId = UUID.randomUUID().toString(),
            selectedAnimes = current.selectedAnimes,
            displayAnime = combined.anime,
            selectedPoints = points,
            transitDate = now.toLocalDate().toString(),
            transitTime = now.toLocalTime().toString(),
            transitZoneId = now.zone.id,
        )
        val ids = points.mapTo(hashSetOf(), PilgrimagePoint::id)
        val order = initial.manualOrderPointIds.filter { it in ids }
        val orderedIds = order.toHashSet()
        val draft = initial.copy(
            selectedAnimes = current.selectedAnimes,
            displayAnime = combined.anime,
            selectedPoints = points,
            manualOrderPointIds = order + points.filterNot { it.id in orderedIds }.map(PilgrimagePoint::id),
            startPointId = if (initial.useCurrentLocation) null else initial.startPointId?.takeIf { it in ids } ?: points.firstOrNull()?.id,
            fixedEndPointId = initial.fixedEndPointId?.takeIf { it in ids } ?: points.lastOrNull()?.id,
        )
        val normalized = draft.withValidEndpointOrder()
        if (normalized != previous) drafts.replace(normalized)
        mutableState.update { it.copy(draftId = draft.draftId) }
        return draft.draftId
    }

    private fun handleFailure(throwable: Throwable) {
        if (throwable is CancellationException) throw throwable
        val message = when (throwable) {
            is ApiException.NotFound -> "Anitabi 暂无这部作品的巡礼数据"
            is ApiException.RateLimited -> "请求过于频繁，请稍后再试"
            is ApiException.Forbidden -> "当前公网 IP 被公共服务拒绝，请更换网络后重试"
            is ApiException.Network -> "网络不可用，可查看已缓存作品"
            is ApiException.Server -> "公共服务暂时不可用，请稍后再试"
            is ApiException.InvalidResponse -> "公共服务返回了无法识别的数据"
            is ApiException.Http -> "公共服务请求失败，请稍后再试"
            else -> throwable.message ?: "加载失败，请稍后再试"
        }
        mutableState.update { it.copy(isLoading = false, errorMessage = message) }
    }

    class Factory(
        private val bangumiApi: BangumiApi,
        private val pilgrimageRepository: PilgrimageRepository,
        private val draftRepository: PlannerDraftRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SearchViewModel(bangumiApi, pilgrimageRepository, draftRepository) as T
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
            val rawId = when {
                point.id.startsWith(prefix) -> point.id.removePrefix(prefix)
                selectedAnimes.size == 1 && "::" !in point.id -> point.id
                else -> return@mapNotNull null
            }
            point.copy(id = rawId, name = point.name.removePrefix("《${anime.nameCn ?: anime.name}》· "))
        }
        anime.subjectId to PilgrimageData(anime, points, points.size)
    }
    return RestoredSearchSelection(data, selectedPoints.mapTo(linkedSetOf()) { point ->
        if ("::" in point.id) point.id else "${selectedAnimes.single().subjectId}::${point.id}"
    })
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

data class SearchUiState(
    val draftId: String? = null,
    val query: String = "",
    val bangumiQuery: String? = null,
    val searchResults: List<Anime> = emptyList(),
    val selectedAnimeData: Map<Long, PilgrimageData> = emptyMap(),
    val loadingAnimeIds: Set<Long> = emptySet(),
    val selectedPointIds: Set<String> = emptySet(),
    val visibleBounds: GeoBounds? = null,
    val isLoading: Boolean = false,
    val showList: Boolean = false,
    val selectedMapProvider: MapProvider? = null,
    val selectionOpen: Boolean = false,
    val plannerOpen: Boolean = false,
    val navigationOpen: Boolean = false,
    val hiddenNavigationTourId: String? = null,
    val aboutOpen: Boolean = false,
    val errorMessage: String? = null,
    /** Bangumi works opened as list-only cards; not part of the selection. */
    val remoteWorks: Map<Long, RemoteWork> = emptyMap(),
) {
    val selectedAnimes: List<Anime>
        get() = selectedAnimeData.values.map(PilgrimageData::anime)

    val combinedPilgrimageData: PilgrimageData?
        get() = mergePilgrimageData(selectedAnimeData.values)

    val mapContentKey: String
        get() = selectedAnimeData.keys.sorted().joinToString(separator = ",")
}

/** A Bangumi work shown as a list-only card. */
data class RemoteWork(
    val anime: Anime,
    val data: PilgrimageData? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
)
