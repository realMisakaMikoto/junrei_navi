package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.currentProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.acceptsLegProvider
import cn.anitabi.navigator.core.model.isUnstarted
import cn.anitabi.navigator.core.model.placeIdsOf
import cn.anitabi.navigator.core.model.withAllWorks
import cn.anitabi.navigator.core.navigation.UNDER_WAY_STATES
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.navigation.stageOf
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.core.navigation.wayAhead
import cn.anitabi.navigator.core.navigation.withoutNews
import cn.anitabi.navigator.core.region.JapanRegion
import cn.anitabi.navigator.core.region.JourneyProviderResolutionException
import cn.anitabi.navigator.core.region.resolveJourneyProvider
import cn.anitabi.navigator.data.images.withMissingLooksOf
import cn.anitabi.navigator.data.local.TourPlanDao
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class TourRepository(
    private val dao: TourPlanDao,
    private val json: Json,
    private val now: () -> Long = System::currentTimeMillis,
    private val classifyRegion: (GeoPoint) -> JapanRegion = { JapanRegion.NON_JAPAN },
    private val classifyTerritory: ((GeoPoint) -> TerritoryRegion?)? = null,
    private val regionDataVersion: () -> String? = { null },
    /** Where many trips are decoded at once, which takes too long for the thread that draws. */
    private val decoding: CoroutineContext = EmptyCoroutineContext,
) {
    private val resolvedRoutes = ConcurrentHashMap<String, TourPlan>()
    private val resolvedProgress = ConcurrentHashMap<String, NavigationProgress>()
    private val writeMutex = Mutex()
    private val mutablePersistedChanges = MutableStateFlow(0L)
    /** Local invalidation signal after a successful write operation; carries no journey contents. */
    val persistedChanges: StateFlow<Long> = mutablePersistedChanges.asStateFlow()
    private var wroteDuringOperation = false
    private val runtimeProgressVersion = AtomicLong()
    private val runtimeProgress = MutableStateFlow<RuntimeProgressStamp?>(null)

    /** The trip whose progress a service notes here; null once the service has let it go. */
    internal val tripNoted: Flow<String?> = runtimeProgress.map { it?.tourId }.distinctUntilChanged()

    /** Keeps the names and pictures that only the record of the trip has by now. Returns the plan as it is kept. */
    suspend fun save(plan: TourPlan, progress: NavigationProgress? = null): TourPlan = writeAtomically {
        val stored = dao.get(plan.id)?.let { entity -> readable { entity.toStoredTour() } }
        val kept = plan.withMissingLooksOf(stored?.selectedPoints.orEmpty())
        persist(kept, progress)
        publishResolved(kept, progress)
        kept
    }

    suspend fun saveUnresolved(plan: TourPlan, progress: NavigationProgress? = null) = writeAtomically {
        persist(plan, progress)
        resolvedRoutes.remove(plan.id)
        resolvedProgress.remove(plan.id)
    }

    suspend fun publishRefreshedRouteIfCurrent(
        expected: SavedTour,
        refreshedPlan: TourPlan,
    ): Boolean = writeAtomically {
        require(expected.storedTour.id == refreshedPlan.id && expected.plan.id == refreshedPlan.id)
        val savedPlan = expected.storedTour.toUnresolvedPlan(
            resolvedMapProvider = expected.plan.mapProvider,
            resolvedRegionDataVersion = expected.plan.regionDataVersion,
        )
        if (StoredTourV2.from(savedPlan, null) != StoredTourV2.from(refreshedPlan, null)) {
            return@writeAtomically false
        }
        val current = recordIfUnchanged(expected) ?: return@writeAtomically false
        // New route legs must not re-derive or persist the user's existing progress.
        publishResolved(refreshedPlan.withMissingLooksOf(current.storedTour.selectedPoints), expected.progress)
        true
    }

    /**
     * Keeps a saved trip that was planned again from another start, for the places still to visit
     * or for another time. Refused when the trip changed while its route was being looked up.
     */
    suspend fun saveReplannedIfCurrent(
        expected: SavedTour,
        replanned: TourPlan,
        progress: NavigationProgress,
    ): Boolean = writeAtomically {
        require(expected.storedTour.id == replanned.id && progress.tourId == replanned.id)
        val current = recordIfUnchanged(expected) ?: return@writeAtomically false
        val plan = replanned.withMissingLooksOf(current.storedTour.selectedPoints)
        persist(plan, progress)
        publishResolved(plan, progress)
        true
    }

    /**
     * Keeps a newly planned trip. A trip of the same places that was never started is the same plan
     * with other settings, so the new one takes its place and trying things out does not fill the
     * list. The names and pictures the old one had stay. One that was started stays, even if [plan]
     * was made from it and still says so: the new trip has not begun. Returns the plan as it is kept.
     */
    suspend fun saveGenerated(plan: TourPlan): TourPlan = withContext(decoding) {
        writeAtomically {
            val id = unstartedTripOfSamePlaces(plan) ?: plan.id.takeIf { dao.get(it) == null } ?: UUID.randomUUID().toString()
            val kept = plan.copy(id = id, state = NavigationState.PLANNED)
                .withMissingLooksOf(unstartedTrip(id)?.selectedPoints.orEmpty())
            persist(kept, null)
            publishResolved(kept, null)
            kept
        }
    }

    /**
     * Gives the places of a trip the names and pictures they lacked when it was planned, as far as
     * [places] have them by now. It stays the trip of the day it was planned on. Once somebody sets out
     * nothing changes any more, which [isInHand] tells before there is any progress: whoever saves that
     * goes by the trip as it was begun.
     */
    internal suspend fun supplementLooks(id: String, places: List<PilgrimagePoint>, isInHand: (String) -> Boolean): Unit = writeAtomically {
        if (isInHand(id)) return@writeAtomically
        val stored = unstartedTrip(id) ?: return@writeAtomically
        val entity = dao.get(id) ?: return@writeAtomically
        val complete = stored.copy(selectedPoints = stored.selectedPoints.withMissingLooksOf(places))
        if (complete == stored) return@writeAtomically
        dao.upsert(entity.copy(storedTourJson = json.encodeToString(StoredTourV2.serializer(), complete)))
        wroteDuringOperation = true
        resolvedRoutes.computeIfPresent(id) { _, plan -> plan.withMissingLooksOf(places) }
    }

    /** Whether the trip is stored and nobody has set out on it. */
    suspend fun isUnstarted(id: String): Boolean = readConsistently { unstartedTrip(id) != null }

    private suspend fun unstartedTripOfSamePlaces(plan: TourPlan): String? {
        val places = placeIdsOf(plan.anime, plan.selectedPoints)
        return (listOf(plan.id) + dao.getIdsMostRecentFirst()).firstOrNull { id ->
            unstartedTrip(id)?.let { stored ->
                stored.schedule?.dayId == plan.schedule?.dayId && placeIdsOf(stored.displayAnime, stored.selectedPoints) == places
            } == true
        }
    }

    private suspend fun unstartedTrip(id: String): StoredTourV2? =
        dao.get(id)?.takeUnless { runtimeProgress.value?.tourId == id }
            ?.let { entity -> readable { entity.toStoredTour() } }?.takeIf { it.isUnstarted }

    /**
     * Stores the trip as stopped, by what is stored of it: how it was planned or changed on the way
     * does not matter, and only a full storage can keep it from ending. Null when the trip is gone.
     */
    internal suspend fun stopTrip(id: String): ProgressCommitResult? = writeAtomically {
        dao.get(id)?.toSavedTour()?.let { storeStopped(it, savedAtEpochMillis = now()) }
    }

    /**
     * Stores every trip that is still under way as stopped, except the one with [startedId], which
     * begins now. They keep the day they were last on the way, and with it their place in the list.
     */
    internal suspend fun stopOtherTrips(startedId: String): Unit = withContext(decoding) {
        writeAtomically {
            for (id in dao.getIdsMostRecentFirst()) {
                if (id == startedId) continue
                val entity = dao.get(id) ?: continue
                val stored = readable { entity.toStoredTour() } ?: continue
                if (stored.navigationState in UNDER_WAY_STATES) storeStopped(entity.toSavedTour(stored), entity.updatedAtEpochMillis)
            }
        }
    }

    private suspend fun storeStopped(trip: SavedTour, savedAtEpochMillis: Long): ProgressCommitResult {
        val reached = trip.progressWithStart
        val stopped = trip.plan.stoppedAt(reached)
        if (stopped != reached) {
            persist(trip.plan, stopped, savedAtEpochMillis)
            // The route stays while the app runs, so going on needs no new one.
            publishResolved(trip.plan, stopped)
        }
        clearRuntimeProgress(trip.plan.id)
        return ProgressCommitResult(trip.plan, stopped)
    }

    /** Deletes a trip for good. Refused, and answered with false, while it is under way. */
    suspend fun delete(id: String): Boolean = writeAtomically {
        if (runtimeProgress.value?.tourId == id) return@writeAtomically false
        dao.delete(id)
        wroteDuringOperation = true
        resolvedRoutes.remove(id)
        resolvedProgress.remove(id)
        true
    }

    /**
     * The trip as it is stored, as long as nobody saved or moved on with it since [expected] was read.
     * Names and pictures that came meanwhile are no such change, see [supplementLooks].
     */
    private suspend fun recordIfUnchanged(expected: SavedTour): SavedTour? {
        val id = expected.storedTour.id
        // Another trip may well be under way, and make a step at this very moment.
        fun stamp() = runtimeProgress.value?.takeIf { it.tourId == id }
        val before = stamp()
        if (before != null && before.progress != expected.progress) return null
        val current = dao.get(id)?.toSavedTour() ?: return null
        return current.takeIf { it.withoutLooks() == expected.withoutLooks() && stamp() == before }
    }

    /**
     * Changes a trip under way. Looking up the new way takes seconds in which the user walks on, so
     * this asks for the stage [expectedProgress] is at, not for the very same step: only a place
     * reached or another one headed for since then refuses the change.
     */
    suspend fun saveActiveEditIfCurrent(
        expectedPlan: TourPlan,
        expectedProgress: NavigationProgress,
        updatedPlan: TourPlan,
        updatedProgress: NavigationProgress,
        /** Called while other route writers are held. A rejected journal edit restores the old route. */
        saveDay: (suspend () -> Boolean)? = null,
    ): Boolean = writeAtomically {
        require(expectedPlan.id == updatedPlan.id && expectedProgress.tourId == updatedPlan.id)
        require(updatedProgress.tourId == updatedPlan.id)
        val expectedStage = expectedPlan.stageOf(expectedProgress)
        val progressStampBefore = runtimeProgress.value
        if (
            progressStampBefore?.tourId == updatedPlan.id &&
            expectedPlan.stageOf(progressStampBefore.progress) != expectedStage &&
            progressStampBefore.progress != updatedProgress
        ) {
            return@writeAtomically false
        }
        val stored = dao.get(updatedPlan.id)?.toStoredTour() ?: return@writeAtomically false
        val storedProgress = stored.toNavigationProgress().withStartAsIn(expectedProgress, stored.startPointId)
        if (
            !stored.matches(expectedPlan, storedProgress) ||
            expectedPlan.stageOf(storedProgress) != expectedStage ||
            resolvedRoutes[updatedPlan.id]?.let { it != expectedPlan } == true ||
            resolvedProgress[updatedPlan.id]?.let {
                expectedPlan.stageOf(it.withStartAsIn(expectedProgress, stored.startPointId)) != expectedStage
            } == true
        ) {
            return@writeAtomically false
        }
        persist(updatedPlan, updatedProgress)
        val progressStampAfter = runtimeProgress.value
        val isStillThere = progressStampAfter == progressStampBefore ||
            progressStampAfter?.tourId == updatedPlan.id && expectedPlan.stageOf(progressStampAfter.progress) == expectedStage
        if (!isStillThere || saveDay != null && !runCatching { saveDay() }.getOrDefault(false)) {
            val latestProgress = progressStampAfter
                ?.takeIf { it.tourId == updatedPlan.id }
                ?.progress
                ?: expectedProgress
            persist(expectedPlan, latestProgress)
            publishResolved(expectedPlan, latestProgress)
            return@writeAtomically false
        }
        publishResolved(updatedPlan, updatedProgress)
        true
    }

    suspend fun saveProgressOnLatestPlan(
        basePlan: TourPlan,
        expectedProgress: NavigationProgress,
        updatedProgress: NavigationProgress,
    ): TourPlan = saveProgressResultOnLatestPlan(
        basePlan = basePlan,
        expectedProgress = expectedProgress,
        updatedProgress = updatedProgress,
    ).plan

    internal suspend fun saveProgressResultOnLatestPlan(
        basePlan: TourPlan,
        expectedProgress: NavigationProgress,
        updatedProgress: NavigationProgress,
    ): ProgressCommitResult = writeAtomically {
        commitProgressOnLatestPlan(basePlan, expectedProgress, updatedProgress)
    }

    fun noteRuntimeProgress(progress: NavigationProgress) {
        while (true) {
            val current = runtimeProgress.value
            if (current?.tourId == progress.tourId && current.progress == progress) return
            val updated = RuntimeProgressStamp(
                tourId = progress.tourId,
                progress = progress,
                version = runtimeProgressVersion.incrementAndGet(),
            )
            if (runtimeProgress.compareAndSet(current, updated)) return
        }
    }

    fun clearRuntimeProgress(tourId: String, expectedProgress: NavigationProgress? = null) {
        while (true) {
            val current = runtimeProgress.value ?: return
            if (current.tourId != tourId || expectedProgress?.let { it != current.progress } == true) return
            if (runtimeProgress.compareAndSet(current, null)) return
        }
    }

    private suspend fun commitProgressOnLatestPlan(
        basePlan: TourPlan,
        expectedProgress: NavigationProgress,
        updatedProgress: NavigationProgress,
    ): ProgressCommitResult {
        require(expectedProgress.tourId == basePlan.id && updatedProgress.tourId == basePlan.id)
        val stored = dao.get(basePlan.id)?.toStoredTour() ?: throw ConcurrentTourUpdateException()
        val latestProgress = resolvedProgress[basePlan.id]
        val changedPlan = resolvedRoutes[basePlan.id]?.takeIf { it != basePlan }
        fun isSaved(plan: TourPlan, progress: NavigationProgress) = stored.matches(plan, progress) &&
            latestProgress?.matchesAfterStartNormalization(progress, stored.startPointId) != false

        if (changedPlan == null) {
            if (!isSaved(basePlan, updatedProgress)) {
                if (!isSaved(basePlan, expectedProgress)) throw ConcurrentTourUpdateException()
                persist(basePlan, updatedProgress)
            }
            publishResolved(basePlan, updatedProgress)
            return ProgressCommitResult(basePlan, updatedProgress)
        }
        // Somebody changed the way while the user went on: how far they are now is what has to be kept.
        val reached = runtimeProgress.value?.takeIf { it.tourId == basePlan.id && it.progress != expectedProgress }?.progress
        if (reached == null || latestProgress == null || !isSaved(changedPlan, expectedProgress)) throw ConcurrentTourUpdateException()
        // On the same way to the same place the change stays; anything else takes it back.
        val isUnderWay = basePlan.stageOf(reached) == changedPlan.stageOf(latestProgress) &&
            basePlan.wayAhead(reached).withoutNews() == changedPlan.wayAhead(reached).withoutNews()
        val committedPlan = if (isUnderWay) changedPlan else basePlan
        persist(committedPlan, reached)
        publishResolved(committedPlan, reached)
        return ProgressCommitResult(committedPlan, reached)
    }

    private suspend fun <T> writeAtomically(block: suspend () -> T): T = writeMutex.withLock {
        withContext(NonCancellable) {
            wroteDuringOperation = false
            try {
                block().also {
                    if (wroteDuringOperation) mutablePersistedChanges.value += 1
                }
            } finally { wroteDuringOperation = false }
        }
    }

    /**
     * Keeps the route while the app runs. A trip that was begun, is not over and has no leg ahead
     * has no route yet, as when it is stopped while that is looked up; kept as if it had one, it
     * would end at the next position.
     */
    private fun publishResolved(plan: TourPlan, progress: NavigationProgress?) {
        if (plan.legs.isEmpty() && progress?.isOver == false) {
            resolvedRoutes.remove(plan.id)
            resolvedProgress.remove(plan.id)
            return
        }
        if (progress == null) {
            resolvedProgress.remove(plan.id)
        } else {
            resolvedProgress[plan.id] = progress
        }
        resolvedRoutes[plan.id] = plan
    }

    private suspend fun persist(plan: TourPlan, progress: NavigationProgress?, savedAtEpochMillis: Long = now()) {
        val stored = StoredTourV2.from(plan, progress)
        val entity = TourPlanEntity(
            id = plan.id,
            storedTourJson = json.encodeToString(StoredTourV2.serializer(), stored),
            legacyPlanJson = null,
            legacyProgressJson = null,
            migrationError = null,
            routeNeedsRefresh = true,
            updatedAtEpochMillis = savedAtEpochMillis,
        )
        try {
            dao.upsert(entity)
            wroteDuringOperation = true
        } catch (failure: Throwable) {
            resolvedRoutes.remove(plan.id)
            resolvedProgress.remove(plan.id)
            throw failure
        }
    }

    suspend fun get(id: String): SavedTour? = readConsistently { dao.get(id)?.toSavedTour() }

    suspend fun getMostRecent(): SavedTour? = readConsistently { dao.getMostRecent()?.toSavedTour() }

    /** Every trip, the one saved last first. */
    suspend fun getSavedTrips(): SavedTrips = readMany {
        val entities = dao.getIdsMostRecentFirst().mapNotNull { id -> dao.get(id) }
        val records = entities.mapNotNull { entity ->
            readable { entity.toSavedTour() }?.let { TripRecord(it, entity.updatedAtEpochMillis) }
        }
        SavedTrips(records, unreadable = entities.size - records.size)
    }

    suspend fun getSavedTours(): List<SavedTour> = getSavedTrips().records.map(TripRecord::tour)

    /** Only new identities are accepted. None of these rows may replace a local or active trip. */
    internal suspend fun restoreCopies(
        copies: List<Pair<StoredTourV2, Long>>,
        attach: suspend () -> Boolean,
    ) = writeAtomically {
        val inserted = mutableListOf<String>()
        try {
            for ((stored, at) in copies) {
                check(dao.get(stored.id) == null)
                dao.upsert(TourPlanEntity(
                    id = stored.id, storedTourJson = json.encodeToString(StoredTourV2.serializer(), stored),
                    legacyPlanJson = null, legacyProgressJson = null, migrationError = null, routeNeedsRefresh = true,
                    updatedAtEpochMillis = at,
                ))
                inserted += stored.id
            }
            check(attach())
            wroteDuringOperation = inserted.isNotEmpty()
        } catch (failure: Throwable) {
            inserted.forEach { dao.delete(it) }
            throw failure
        }
    }

    suspend fun getMostRecentInStates(states: Set<NavigationState>): SavedTour? = readMany { findMostRecentInStates(states) }

    suspend fun getMostRecentInStatesNewerThan(
        states: Set<NavigationState>,
        tourId: String,
    ): SavedTour? = readMany { findMostRecentInStates(states, stopAtTourId = tourId) }

    private suspend fun findMostRecentInStates(
        states: Set<NavigationState>,
        stopAtTourId: String? = null,
    ): SavedTour? {
        for (id in dao.getIdsMostRecentFirst()) {
            if (id == stopAtTourId) return null
            val entity = dao.get(id) ?: continue
            val stored = readable { entity.toStoredTour() } ?: continue
            if (stored.navigationState !in states) continue
            return entity.toSavedTour(stored)
        }
        return null
    }

    suspend fun getMostRecentRecoveryError(): String? = readConsistently { dao.getMostRecentMigrationError() }

    private suspend fun <T> readConsistently(block: suspend () -> T): T = writeMutex.withLock { block() }

    private suspend fun <T> readMany(block: suspend () -> T): T = withContext(decoding) { readConsistently(block) }

    /** Null for a record this version cannot read: it stays stored, and hides no other trip. */
    private suspend fun <T> readable(read: suspend () -> T?): T? = try {
        read()
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun TourPlanEntity.toSavedTour(): SavedTour? =
        toStoredTour()?.let { toSavedTour(it) }

    private fun TourPlanEntity.toSavedTour(stored: StoredTourV2): SavedTour {
        val routing = try {
            resolveStoredRouting(stored)
        } catch (exception: JourneyProviderResolutionException) {
            return unresolvedSavedTour(stored, StoredRoutingError.fromCode(exception.code))
        } catch (exception: StoredRoutingResolutionException) {
            return unresolvedSavedTour(stored, exception.error)
        }
        val resolved = resolvedRoutes[id]
            ?.takeIf { plan ->
                plan.mapProvider.currentProvider == routing.provider.currentProvider &&
                    plan.regionDataVersion == routing.regionDataVersion &&
                    plan.hasValidResolvedRoute()
            }
        return SavedTour(
            storedTour = stored,
            plan = resolved ?: stored.toUnresolvedPlan(
                resolvedMapProvider = routing.provider,
                resolvedRegionDataVersion = routing.regionDataVersion,
            ),
            progress = if (resolved == null) {
                stored.toNavigationProgress()
            } else {
                resolvedProgress[id] ?: stored.toNavigationProgress()
            },
            // A map app plans its own route, so such a trip is complete as it is stored.
            routeNeedsRefresh = resolved == null && stored.externalMap == null,
        )
    }

    private fun unresolvedSavedTour(
        stored: StoredTourV2,
        error: StoredRoutingError,
    ): SavedTour {
        val hint = stored.storedRoutingHint()
        return SavedTour(
            storedTour = stored,
            plan = stored.toUnresolvedPlan(
                resolvedMapProvider = hint.provider,
                resolvedRegionDataVersion = hint.regionDataVersion,
            ),
            progress = stored.toNavigationProgress(),
            routeNeedsRefresh = true,
            routingError = error,
        )
    }

    private suspend fun TourPlanEntity.toStoredTour(): StoredTourV2? =
        storedTourJson?.let { json.decodeFromString(StoredTourV2.serializer(), it).withAllWorks() }
            ?: migrateLegacyTour()

    private fun StoredTourV2.matches(
        expectedPlan: TourPlan,
        expectedProgress: NavigationProgress,
    ): Boolean {
        // A trip whose region cannot be told is read with what its record says, so it is compared that way.
        val routing = runCatching { resolveStoredRouting(this) }.getOrElse { storedRoutingHint() }
        if (routing.provider.currentProvider != expectedPlan.mapProvider.currentProvider) return false
        val expected = StoredTourV2.from(expectedPlan, expectedProgress)
        val restoredPlan = toUnresolvedPlan(
            resolvedMapProvider = routing.provider,
            resolvedRegionDataVersion = routing.regionDataVersion,
        )
        val restoredProgress = toNavigationProgress().withStartAsIn(expectedProgress, startPointId)
        val normalized = copy(
            departureTime = null,
            transitTimeMode = restoredPlan.transitTimeMode,
            transitAnchorTime = restoredPlan.transitAnchorTime,
            completedPointIds = restoredProgress.completedPointIds,
            isStartUnseen = restoredProgress.isStartUnseen,
            // Which place is ahead follows from the legs, and those are not stored: the record names the one of
            // the route it was written with, or the start, where that did not count as reached yet.
            activePointId = expected.activePointId,
            activeLegIndex = restoredProgress.legIndex,
            mapProvider = expected.mapProvider,
            regionDataVersion = routing.regionDataVersion,
        )
        return normalized == expected
    }

    private fun NavigationProgress.matchesAfterStartNormalization(
        expected: NavigationProgress,
        deterministicStartPointId: String?,
    ): Boolean = withStartAsIn(expected, deterministicStartPointId) == expected

    /**
     * The place a trip starts at counts as reached from the first moment. Older records and a trip
     * not begun yet do not say so, and nothing of whether anybody was seen there either.
     */
    private fun NavigationProgress.withStartAsIn(expected: NavigationProgress, startPointId: String?): NavigationProgress =
        if (startPointId != null && startPointId in expected.completedPointIds && startPointId !in completedPointIds) {
            copy(completedPointIds = completedPointIds + startPointId, isStartUnseen = expected.isStartUnseen)
        } else {
            this
        }

    private suspend fun TourPlanEntity.migrateLegacyTour(): StoredTourV2? {
        val legacyPlan = legacyPlanJson ?: return null
        return runCatching {
            val plan = json.decodeFromString(TourPlan.serializer(), legacyPlan)
            val progress = legacyProgressJson?.let {
                json.decodeFromString(NavigationProgress.serializer(), it)
            }
            StoredTourV2.from(plan, progress)
        }.onSuccess { stored ->
            dao.finishLegacyMigration(
                id = id,
                storedTourJson = json.encodeToString(StoredTourV2.serializer(), stored),
                updatedAtEpochMillis = now(),
            )
        }.onFailure {
            dao.recordMigrationError(id, RECOVERY_ERROR_MESSAGE)
        }.getOrNull()
    }

    private fun resolveStoredRouting(stored: StoredTourV2): StoredRoutingResolution {
        val territoryClassifier = classifyTerritory
        if (territoryClassifier == null) {
            // Japanese transit was stored as GOOGLE (or with no provider) before v0.4.
            val provider = stored.mapProvider?.takeUnless { it == MapProvider.GOOGLE } ?: when {
                stored.mode == TravelMode.TRANSIT && stored.selectedPoints.isJapanOnly() -> MapProvider.TRANSITOUS
                else -> MapProvider.GOOGLE
            }
            return StoredRoutingResolution(provider = provider, regionDataVersion = stored.regionDataVersion)
        }
        val resolved = resolveJourneyProvider(
            start = stored.start,
            destinations = stored.selectedPoints.map { it.coordinate },
            mode = stored.mode,
            classify = territoryClassifier,
        )
        val currentRegionDataVersion = regionDataVersion()?.takeIf(String::isNotBlank)
            ?: throw StoredRoutingResolutionException(StoredRoutingError.REGION_DATA_OUTDATED)
        return StoredRoutingResolution(
            provider = resolved.provider,
            regionDataVersion = currentRegionDataVersion,
        )
    }

    private fun List<PilgrimagePoint>.isJapanOnly(): Boolean =
        map { classifyRegion(it.coordinate) }.all { it == JapanRegion.JAPAN }

    companion object {
        const val RECOVERY_ERROR_MESSAGE = NavigationMessageCopy.OLD_TRIP_UNREADABLE
    }
}

/** A route held in memory is reused only while every leg still comes from the trip's provider. */
private fun TourPlan.hasValidResolvedRoute(): Boolean = legs.all(::acceptsLegProvider)

private data class StoredRoutingResolution(
    val provider: MapProvider,
    val regionDataVersion: String?,
)

/** Before v0.4 a Japanese transit trip was stored as GOOGLE; it is resolved again on read. */
private fun StoredTourV2.storedRoutingHint(): StoredRoutingResolution = StoredRoutingResolution(
    provider = mapProvider ?: MapProvider.GOOGLE,
    regionDataVersion = regionDataVersion,
)

private class StoredRoutingResolutionException(
    val error: StoredRoutingError,
) : IllegalStateException(error.name)
