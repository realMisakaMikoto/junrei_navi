package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.local.TourPlanDao
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Writing to a trip while the user goes on: what they do on the way must not refuse it, a place reached must. */
class ActiveTripSaveTest {
    private val dao = HookedTourDao()
    private val repository = TourRepository(dao, ApiHttpClient.defaultJson, now = { 123L })
    private val plan = transitPlan()
    private val edited = plan.copy(attribution = listOf("edited"))
    private val onTheWay = NavigationProgress(plan.id, state = NavigationState.NAVIGATING)

    /** What happens within the few seconds it takes to look up the way to the changed stops. */
    private val stillOnTheWay = mapOf(
        "a turn" to onTheWay.copy(stepIndex = 2),
        "a change of trains" to onTheWay.copy(legIndex = 1),
        "off the route" to onTheWay.copy(offRouteSinceEpochMillis = 5L, lastRerouteEpochMillis = 20L),
    )

    @Test
    fun `later stops can be changed while the user walks on towards the same place`() = runBlocking {
        stillOnTheWay.forEach { (what, current) ->
            repository.save(plan, onTheWay)
            repository.noteRuntimeProgress(current)
            repository.saveProgressOnLatestPlan(plan, onTheWay, current)

            assertTrue(what, repository.saveActiveEditIfCurrent(plan, onTheWay, edited, current))
            assertEquals(what, edited.attribution, requireNotNull(repository.get(plan.id)).plan.attribution)
        }
    }

    @Test
    fun `later stops can be changed although the user makes a turn while they are written`() = runBlocking {
        stillOnTheWay.forEach { (what, current) ->
            repository.save(plan, onTheWay)
            repository.noteRuntimeProgress(onTheWay)
            dao.afterWrite = { repository.noteRuntimeProgress(current) }

            assertTrue(what, repository.saveActiveEditIfCurrent(plan, onTheWay, edited, onTheWay))
            assertEquals(what, edited.attribution, requireNotNull(repository.get(plan.id)).plan.attribution)
        }
    }

    @Test
    fun `a place reached or another one headed for refuses the change, before and while it is written`() = runBlocking {
        val movedOn = mapOf(
            "arriving" to onTheWay.copy(legIndex = 2, state = NavigationState.ARRIVING),
            "reached" to onTheWay.copy(legIndex = 2, state = NavigationState.DWELLING, completedPointIds = setOf("first")),
            "the next one" to onTheWay.copy(legIndex = 3, completedPointIds = setOf("first")),
            "ended" to onTheWay.copy(state = NavigationState.ENDED),
        )
        movedOn.forEach { (what, current) ->
            repository.save(plan, onTheWay)
            repository.noteRuntimeProgress(current)
            assertFalse(what, repository.saveActiveEditIfCurrent(plan, onTheWay, edited, onTheWay))

            repository.save(plan, onTheWay)
            repository.noteRuntimeProgress(onTheWay)
            dao.afterWrite = { repository.noteRuntimeProgress(current) }
            assertFalse("$what meanwhile", repository.saveActiveEditIfCurrent(plan, onTheWay, edited, onTheWay))
            val restored = requireNotNull(repository.get(plan.id))
            assertEquals(what, plan.attribution, restored.plan.attribution)
            assertEquals(what, current, restored.progress)
        }
    }

    @Test
    fun `a change of the later stops outlives the turns made before guidance takes it over`() = runBlocking {
        stillOnTheWay.forEach { (what, current) ->
            repository.save(plan, onTheWay)
            repository.noteRuntimeProgress(onTheWay)
            assertTrue(what, repository.saveActiveEditIfCurrent(plan, onTheWay, edited, onTheWay))

            repository.noteRuntimeProgress(current)
            val committed = repository.saveProgressResultOnLatestPlan(plan, onTheWay, current)

            assertEquals(what, edited, committed.plan)
            val restored = requireNotNull(repository.get(plan.id))
            assertEquals(what, edited.attribution, restored.plan.attribution)
            assertEquals(what, current, restored.progress)
        }
    }

    @Test
    fun `new times of a train outlive the turns made before guidance takes them over`() = runBlocking {
        fun at(minute: Int) = "2026-12-22T09:%02d:00+09:00".format(minute)
        fun byTrain(late: Int) = plan.copy(
            legs = plan.legs.mapIndexed { index, leg ->
                val train = TransitLegDetails("TRAIN", scheduledDepartureTime = at(10), departureTime = at(10 + late), arrivalTime = at(30 + late))
                if (index == 1) leg.copy(transit = train.copy(realtime = late > 0)) else leg
            },
        )
        val onTime = byTrain(late = 0)
        val delayed = byTrain(late = 5)
        val turned = onTheWay.copy(stepIndex = 2)
        repository.save(onTime, onTheWay)
        repository.noteRuntimeProgress(onTheWay)
        assertTrue(repository.saveActiveEditIfCurrent(onTime, onTheWay, delayed, onTheWay))

        repository.noteRuntimeProgress(turned)
        val committed = repository.saveProgressResultOnLatestPlan(onTime, onTheWay, turned)

        assertEquals(delayed, committed.plan)
        assertEquals(turned, committed.progress)
    }

    @Test
    fun `a turn on the old way does not become a position on a new one`() = runBlocking {
        val otherWay = plan.copy(legs = listOf(plan.legs.last().copy(destinationPointId = "first"), plan.legs.last()))
        val changedTrains = onTheWay.copy(legIndex = 1)
        repository.save(plan, onTheWay)
        assertTrue(repository.saveActiveEditIfCurrent(plan, onTheWay, otherWay, onTheWay))
        repository.noteRuntimeProgress(changedTrains)

        val committed = repository.saveProgressResultOnLatestPlan(plan, onTheWay, changedTrains)

        assertEquals("the leg index belongs to the way it was made on", plan, committed.plan)
        assertEquals(changedTrains, committed.progress)
    }

    @Test
    fun `a trip whose region is not known can be stopped`() = runBlocking {
        repository.save(plan, onTheWay)
        val unknownRegion = TourRepository(
            dao = dao,
            json = ApiHttpClient.defaultJson,
            now = { 456L },
            classifyTerritory = { null },
            regionDataVersion = { null },
        )
        val reopened = requireNotNull(unknownRegion.get(plan.id))
        assertEquals(StoredRoutingError.REGION_UNRESOLVED, reopened.routingError)

        val stopped = requireNotNull(reopened.progress).copy(state = NavigationState.PLANNED)
        assertTrue(unknownRegion.saveActiveEditIfCurrent(reopened.plan, reopened.progress, reopened.plan, stopped))
        assertEquals(NavigationState.PLANNED, requireNotNull(unknownRegion.get(plan.id)).progress?.state)
    }

    @Test
    fun `a trip opened again during a stay can be stopped`() = runBlocking {
        val staying = onTheWay.copy(
            legIndex = 2,
            state = NavigationState.DWELLING,
            completedPointIds = setOf("first"),
            dwellingUntilEpochMillis = 900_000L,
        )
        repository.save(plan, staying)
        val afterRestart = TourRepository(dao, ApiHttpClient.defaultJson, now = { 456L })
        val reopened = requireNotNull(afterRestart.get(plan.id))
        val progress = requireNotNull(reopened.progress)
        assertEquals(staying, progress)

        afterRestart.saveProgressOnLatestPlan(
            basePlan = reopened.plan,
            expectedProgress = progress,
            updatedProgress = progress.copy(state = NavigationState.PLANNED, dwellingUntilEpochMillis = null),
        )

        assertEquals(NavigationState.PLANNED, requireNotNull(afterRestart.get(plan.id)).progress?.state)
    }

    @Test
    fun `a trip stopped while its route is looked up again still needs that route`() = runBlocking {
        repository.save(plan, onTheWay)
        val afterRestart = TourRepository(dao, ApiHttpClient.defaultJson, now = { 456L })
        val reopened = requireNotNull(afterRestart.get(plan.id))
        val progress = requireNotNull(reopened.progress)
        assertTrue(reopened.routeNeedsRefresh)

        val stopped = progress.copy(state = NavigationState.PLANNED)
        assertTrue(afterRestart.saveActiveEditIfCurrent(reopened.plan, progress, reopened.plan, stopped))

        val waiting = requireNotNull(afterRestart.get(plan.id))
        assertEquals(stopped, waiting.progress)
        assertTrue("without a leg ahead the trip would be over at the next position", waiting.routeNeedsRefresh)
        val again = stopped.copy(state = NavigationState.NAVIGATING)
        assertTrue("and it can be changed later on", afterRestart.saveActiveEditIfCurrent(waiting.plan, stopped, waiting.plan, again))
    }

    @Test
    fun `a trip under way goes on although an older version stored it without the work of a later stop`() = runBlocking {
        val later = PilgrimagePoint("2::later", "《TEST_ONLY_B》· later", GeoPoint(3.0, 1.0))
        val places = plan.selectedPoints + later
        repository.save(plan.copy(selectedPoints = places, orderedPoints = places), onTheWay)
        val written = requireNotNull(dao.get(plan.id))
        val record = ApiHttpClient.defaultJson.decodeFromString(StoredTourV2.serializer(), requireNotNull(written.storedTourJson))
        val before = record.copy(selectedAnimes = listOf(plan.anime))
        dao.upsert(written.copy(storedTourJson = ApiHttpClient.defaultJson.encodeToString(StoredTourV2.serializer(), before)))
        val afterUpdate = TourRepository(dao, ApiHttpClient.defaultJson, now = { 456L })
        val reopened = requireNotNull(afterUpdate.get(plan.id))
        val progress = requireNotNull(reopened.progress)
        val reached = progress.copy(completedPointIds = setOf("first"))

        afterUpdate.saveProgressOnLatestPlan(reopened.plan, progress, reached)
        assertEquals(setOf("first"), requireNotNull(afterUpdate.get(plan.id)).progress?.completedPointIds)
        assertTrue(afterUpdate.saveActiveEditIfCurrent(reopened.plan, reached, plan, reached))
    }

    /** A walk to the station, a ride and a walk to the first place; then on to the second. */
    private fun transitPlan(): TourPlan {
        val places = listOf("first" to 1.0, "second" to 2.0).map { (id, latitude) -> PilgrimagePoint(id, id, GeoPoint(latitude, 1.0)) }
        fun leg(from: Double, to: Double, destination: String?) = TourLeg(
            from = GeoPoint(from, 1.0),
            to = GeoPoint(to, 1.0),
            mode = TravelMode.TRANSIT,
            geometry = emptyList(),
            steps = emptyList(),
            distanceMeters = 100.0,
            durationSeconds = 60.0,
            source = "TEST_ONLY",
            destinationPointId = destination,
        )
        return TourPlan(
            id = "tour",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = places,
            orderedPoints = places,
            legs = listOf(leg(0.0, 0.1, null), leg(0.1, 0.9, null), leg(0.9, 1.0, "first"), leg(1.0, 2.0, "second")),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 240.0,
            attribution = listOf("TEST_ONLY"),
            departureTime = "2026-12-22T09:00:00Z",
            transitAnchorTime = "2026-12-22T09:00:00Z",
            initialStart = GeoPoint(0.0, 1.0),
        )
    }
}

/** Lets something happen right after the next record was written. */
private class HookedTourDao(private val memory: MemoryTourDao = MemoryTourDao()) : TourPlanDao by memory {
    var afterWrite: (() -> Unit)? = null

    override suspend fun upsert(entity: TourPlanEntity) {
        memory.upsert(entity)
        afterWrite?.also { afterWrite = null }?.invoke()
    }
}
