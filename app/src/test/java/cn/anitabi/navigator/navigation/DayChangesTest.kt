package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.journal.*
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import cn.anitabi.navigator.ui.planner.RecordedRoutes
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DayChangesTest {
    private val now = Instant.parse("2026-12-28T09:00:00Z")
    private val work = Anime(900, "TEST_ONLY")
    private val start = GeoPoint(35.0, 136.0)
    private val scenes = listOf("大厅", "楼梯", "河边步道").mapIndexed { i, name ->
        Scene(PilgrimagePoint("900::$i", name, GeoPoint(35.001 + i * 0.001, 136.0)), work)
    }
    private val station = personalPlace("桑名站", GeoPoint(35.004, 136.0))
    private val stops = scenes.mapIndexed { i, scene -> DayStop(scene, 10, required = i != 2) }
    private val day = JournalDay("2026-12-28", stops, zone = "Asia/Tokyo", station = station, returnBy = "18:30")
    private val trip = Journey("桑名", listOf(day)).addDay()
    private val later = trip.days.last().id
    private val journal = Journal(journeys = listOf(trip))
    private val points = day.sites.map { it.point }
    private val ids = points.map { it.id }
    private val plan = TourPlan(
        "test", work, points, points,
        (listOf(start) + points.map { it.coordinate }).zipWithNext { a, b -> a to b }.mapIndexed { n, (a, b) ->
            TourLeg(a, b, TravelMode.WALK, listOf(a, b), emptyList(), 100.0, 60.0, "TEST_ONLY", destinationPointId = ids[n])
        },
        TravelMode.WALK, RouteObjective.FASTEST, EndPolicy.FIXED, 240.0, emptyList(),
        initialStart = start, schedule = day.draft("桑名", now).schedule,
    )
    private val going = NavigationProgress(plan.id, state = NavigationState.NAVIGATING)
    private val walking = NavigationRuntimeState(plan, going, start, isRunning = true)
    private val routes = RecordedRoutes()
    private val planner = TourPlanner(roadProvider = routes, transitProvider = routes,
        classifyTerritory = { TerritoryRegion.OTHER }, regionDataVersion = { "TEST_ONLY" })
    private val choice = DayChange(ids, skip = setOf(ids[0]), move = mapOf(ids[2] to later))

    @After fun reset() = NavigationRuntime.set(NavigationRuntimeState())

    @Test fun directDragLeavesTheCurrentTargetAndReturnStationLocked() {
        val edit = DayChange(listOf("ride", "a", "later", "b", "skip", "c", "station"),
            skip = setOf("skip"), move = mapOf("later" to "tomorrow"))
        val fixed = setOf("ride", "station")
        assertEquals(listOf("a", "b", "c"), edit.movable(fixed))
        val changed = edit.reorder(2, 0, fixed)
        assertEquals(edit.copy(ordered = listOf("ride", "c", "later", "a", "skip", "b", "station")), changed)
        assertEquals(edit, changed.reorder(0, 2, fixed))
        assertEquals(edit, edit.reorder(0, 3, fixed))
    }

    @Test fun yesterdayAndExpiredPreviewsCannotReceiveMoves() = runTest {
        val yesterday = journal.editDay(later) { it.copy(date = "2026-12-27") }
        assertTrue(runCatching { planChange(walking, yesterday, choice, planner, now) }.isFailure)
        val beforeMidnight = Instant.parse("2026-12-29T14:59:55Z")
        val preview = planChange(walking, journal, choice, planner, beforeMidnight)
        assertTrue(preview.current(walking, journal, beforeMidnight))
        assertFalse(preview.current(walking, journal, beforeMidnight.plusSeconds(10)))
        assertTrue(runCatching { planChange(walking, journal, choice, planner, beforeMidnight.plusSeconds(10)) }.isFailure)
        val summary = cn.anitabi.navigator.ui.copy.NavigationCopy.finished(preview.plan, going.copy(completedPointIds = setOf(ids[1])))
        assertEquals("今天结束 · 已到 1 个 · 改期 1 个 · 跳过 1 个", summary)
        assertEquals(listOf("已到 1 个", "改期 1 个", "跳过 1 个"),
            cn.anitabi.navigator.ui.copy.NavigationCopy.completionCounts(preview.plan, going.copy(completedPointIds = setOf(ids[1]))))
    }

    @Test fun timeToStationUsesTheCurrentLegAndOnlyUnspentTime() {
        val half = walking.copy(routePosition = RoutePosition(start, 50.0, 100.0, 0.0, 0, 0f))
        assertEquals(now.plusSeconds(33 * 60 + 30), half.finishAt(now))
        val staying = half.copy(progress = going.copy(state = NavigationState.DWELLING, completedPointIds = setOf(ids[0]),
            dwellingUntilEpochMillis = now.plusSeconds(120).toEpochMilli()))
        assertEquals(now.plusSeconds(25 * 60), staying.finishAt(now))
        assertEquals(now.plusSeconds(30 * 60), plan.schedule?.deadline)
        assertEquals(ids[2], staying.optionalStop()?.id)
        assertNull(staying.copy(isLocationStale = true).finishAt(now))
        assertNull(staying.copy(isLocationLost = true).finishAt(now))
    }

    @Test fun movingAStopOnlyPreviewsAndKeepsDonePicturesAndLastTrain() = runTest {
        val done = journal.record(Visit(scenes[0], Shooting.SHOT, dayId = day.id, stopId = stops[0].id))
        val staying = walking.copy(progress = going.copy(state = NavigationState.DWELLING, completedPointIds = setOf(ids[0]),
            dwellingUntilEpochMillis = now.plusSeconds(120).toEpochMilli()), currentLocation = points[0].coordinate)
        val change = DayChange(ids.drop(1), move = mapOf(ids[2] to later), extra = 10)
        val preview = planChange(staying, done, change, planner, now)
        assertEquals(3, done.day(day.id)!!.stops.size)
        assertTrue(done.day(later)!!.stops.isEmpty())
        assertEquals(1, done.visits.size)
        val updated = preview.to!!.days.first()
        assertEquals(20, updated.stops.first().minutes)
        assertEquals(StopStatus.REACHED, updated.stops.first().status)
        assertEquals(stops.last(), preview.to.days.last().stops.single())
        assertEquals("18:30", updated.returnBy)
        assertEquals(station, updated.station)
        assertEquals(listOf(ids[1], station.id), preview.plan.orderedPoints.map { it.id })
        assertEquals(now.plusSeconds(24 * 60), preview.finish)
        assertEquals(-1, preview.progress.legIndex)
        assertEquals(setOf(ids[0]), preview.progress.completedPointIds)
        val restored = StoredTourV2.from(preview.plan, preview.progress)
        assertEquals(station.id, restored.fixedEndPointId)
        assertEquals(plan.schedule?.deadline, restored.toUnresolvedPlan().schedule?.deadline)
        assertEquals(now.plusSeconds(12 * 60).toEpochMilli(), restored.dwellingUntilEpochMillis)
    }

    @Test fun aPreviewExpiresWhenTheDayTrainPositionOrNavigationChanges() = runTest {
        val view = planChange(walking, journal, choice, planner, now)
        assertTrue(view.current(walking, journal, now))
        assertFalse(view.current(walking, journal, now.plusSeconds(61)))
        assertFalse(view.current(walking.copy(currentLocation = points.last().coordinate), journal, now))
        assertFalse(view.current(walking.copy(isLocationLost = true), journal, now))
        assertFalse(view.current(walking.copy(connectionNotice = "延误"), journal, now))
        assertFalse(view.current(walking.copy(rideKey = "another-ride"), journal, now))
        assertFalse(view.current(walking.copy(progress = going.copy(legIndex = 1)), journal, now))
        assertFalse(view.current(walking, journal.editDay(day.id) { it.copy(returnBy = "17:00") }, now))
        assertTrue(runCatching { planChange(walking, journal, DayChange(ids, skip = setOf(station.id)), planner, now) }.isFailure)
    }

    @Test fun aMissedTransferNeverShowsAnOnTimeReturn() {
        val train = TransitLegDetails("SUBWAY", departureTime = now.plusSeconds(700).toString(),
            arrivalTime = now.plusSeconds(840).toString())
        val ride = plan.legs[1].copy(mode = TravelMode.TRANSIT, transit = train)
        val way = plan.copy(mode = TravelMode.TRANSIT, legs = listOf(plan.legs.first(), ride) + plan.legs.drop(2))
        val rideState = walking.copy(plan = way)
        assertNotNull(rideState.finishAt(now))
        assertNull(rideState.finishAt(now.plusSeconds(41)))
        assertNull(rideState.copy(hasOldTimes = true).finishAt(now))
    }

    @Test fun anExternalMapKeepsItsTargetAndNeverAsksForRoadDirections() = runTest {
        val outside = walking.copy(plan = plan.forExternalMap())
        assertTrue(runCatching { planChange(outside, journal, choice, planner, now) }.isFailure)
        val next = planChange(outside, journal, choice.copy(skip = emptySet()), planner, now)
        assertEquals(listOf(ids[0], ids[1], station.id), next.plan.legs.map { it.destinationPointId })
        assertNotNull(next.plan.externalMap)
        assertNull(next.finish)
        assertEquals(0, routes.requests)
    }

    @Test fun confirmationHandsTheSavedDayToTheServiceAndCannotApplyTwice() = runTest {
        val directory = Files.createTempDirectory("change").toFile()
        try {
            val repo = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson)
            val store = JournalStore(directory)
            assertTrue(store.update { journal })
            repo.save(plan, going)
            repo.noteRuntimeProgress(going)
            NavigationRuntime.set(walking)
            val preview = planChange(walking, journal, choice, planner, now)
            val service = object : RunningGuidance {
                var calls = 0
                override fun activeTourId() = plan.id
                override fun stop(plan: TourPlan) = error("No interruption")
                override suspend fun reload(plan: TourPlan): TourReloadResult {
                    calls++
                    assertEquals(preview.plan, repo.get(plan.id)?.plan)
                    assertEquals(preview.to, store.state.value.journeys.single())
                    NavigationRuntime.set(walking.copy(plan = plan, progress = preview.progress))
                    return TourReloadResult.RELOADED
                }
            }
            assertEquals(0, service.calls)
            assertTrue(applyChange(preview, repo, store, service) { now })
            assertFalse(applyChange(preview, repo, store, service) { now })
            assertEquals(1, service.calls)
            assertEquals(StopStatus.SKIPPED, store.state.value.day(day.id)?.stops?.first()?.status)
            assertEquals(stops.last(), store.state.value.day(later)?.stops?.single())
            assertEquals(listOf(ids[1], station.id), repo.get(plan.id)?.plan?.orderedPoints?.map { it.id })
        } finally { directory.deleteRecursively() }
    }

    @Test fun aJournalConflictDuringCommitRestoresTheSavedRoute() = runTest {
        val repo = TourRepository(MemoryTourDao(), ApiHttpClient.defaultJson)
        repo.save(plan, going)
        val preview = planChange(walking, journal, choice, planner, now)
        assertFalse(repo.saveActiveEditIfCurrent(plan, going, preview.plan, preview.progress) { false })
        assertEquals(plan, repo.get(plan.id)?.plan)
    }
}
