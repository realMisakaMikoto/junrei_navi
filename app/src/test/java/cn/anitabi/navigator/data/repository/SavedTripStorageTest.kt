package cn.anitabi.navigator.data.repository

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.region.JapanRegion
import cn.anitabi.navigator.data.local.TourPlanEntity
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What 我的行程 keeps: which trips a new plan replaces, what a deletion takes away, and broken records. */
class SavedTripStorageTest {
    private val dao = MemoryTourDao()
    private var time = 1_000L
    private val repository = TourRepository(dao, ApiHttpClient.defaultJson, now = { time })
    private val places = listOf("a", "b", "c").map(::place)

    @Test
    fun `planning the same places again replaces the trip that was never started`() = runBlocking {
        repository.saveGenerated(trip("first"))
        time = 2_000L
        val kept = repository.saveGenerated(trip("second", mode = TravelMode.BIKE, points = places.reversed()))

        assertEquals("first", kept.id)
        val only = repository.getSavedTrips().records.single()
        assertEquals("first", only.tour.storedTour.id)
        assertEquals(TravelMode.BIKE, only.tour.storedTour.mode)
        assertEquals(2_000L, only.savedAtEpochMillis)
        assertEquals("The new route is the one in memory", kept, only.tour.plan)
    }

    @Test
    fun `beginning at a chosen place alone does not make a trip a started one`() = runBlocking {
        repository.save(trip("first", start = places.first().coordinate), NavigationProgress("first", completedPointIds = setOf("a")))

        assertEquals("first", repository.saveGenerated(trip("second")).id)
    }

    @Test
    fun `trips on which a place was reached, under way or over are kept`() = runBlocking {
        val reached = NavigationProgress("reached", completedPointIds = setOf("b"))
        repository.save(trip("reached"), reached)
        repository.save(trip("moving"), NavigationProgress("moving", state = NavigationState.NAVIGATING))
        repository.save(trip("walked"), NavigationProgress("walked", completedPointIds = setOf("a", "b", "c"), state = NavigationState.COMPLETED))
        repository.save(trip("ended"), NavigationProgress("ended", state = NavigationState.ENDED))

        assertEquals("new", repository.saveGenerated(trip("new")).id)
        assertEquals(setOf("reached", "moving", "walked", "ended", "new"), ids())
        assertEquals(reached, repository.get("reached")?.progress)
    }

    @Test
    fun `a plan made from a trip that was begun since is another trip`() = runBlocking {
        val reached = NavigationProgress("begun", completedPointIds = setOf("b"))
        repository.save(trip("begun"), reached)
        repository.saveGenerated(trip("other places", points = places.dropLast(1)))

        val kept = repository.saveGenerated(trip("begun", points = places.reversed()))

        assertFalse(kept.id in setOf("begun", "other places"))
        assertEquals(kept, repository.get(kept.id)?.plan)
        assertEquals(reached, repository.get("begun")?.progress)
        assertEquals(places, repository.get("begun")?.plan?.orderedPoints)
        assertEquals(listOf(true, false, false), listOf(kept.id, "begun", "gone").map { repository.isUnstarted(it) })
    }

    @Test
    fun `a new order belongs to its own trip before another one of the same places`() = runBlocking {
        repository.save(trip("own"))
        repository.save(trip("stopped at the start"))

        assertEquals("own", repository.saveGenerated(trip("own", points = places.reversed())).id)
        assertEquals(places, repository.get("stopped at the start")?.plan?.orderedPoints)
    }

    @Test
    fun `other places or another work make another trip`() = runBlocking {
        repository.saveGenerated(trip("first"))

        assertEquals("fewer", repository.saveGenerated(trip("fewer", points = places.dropLast(1))).id)
        assertEquals("other", repository.saveGenerated(trip("other").copy(anime = Anime(9, "TEST_ONLY_9"))).id)
        assertEquals(setOf("first", "fewer", "other"), ids())
    }

    @Test
    fun `the trip that guidance holds is neither replaced nor deleted`() = runBlocking {
        repository.saveGenerated(trip("first"))
        repository.noteRuntimeProgress(NavigationProgress("first"))

        assertFalse(repository.delete("first"))
        assertEquals("second", repository.saveGenerated(trip("second")).id)
        assertEquals(setOf("first", "second"), ids())

        repository.clearRuntimeProgress("first")
        assertTrue(repository.delete("first"))
        assertEquals(setOf("second"), ids())
    }

    @Test
    fun `planning a trip again is refused by a step of its own, not by one of the trip under way`() = runBlocking {
        repository.save(trip("waiting"))
        val opened = requireNotNull(repository.get("waiting"))
        val anew = trip("waiting", points = places.reversed())
        fun stepOf(id: String): () -> Unit = {
            repository.noteRuntimeProgress(NavigationProgress(id, legIndex = 1, state = NavigationState.NAVIGATING))
        }

        dao.onRead = stepOf("under way")
        assertTrue(repository.saveReplannedIfCurrent(opened, anew, NavigationProgress("waiting")))
        assertEquals(places.reversed(), repository.get("waiting")?.plan?.orderedPoints)

        val again = requireNotNull(repository.get("waiting"))
        dao.onRead = stepOf("waiting")
        assertFalse(repository.saveReplannedIfCurrent(again, trip("waiting"), NavigationProgress("waiting")))
    }

    @Test
    fun `a deleted trip leaves nothing behind and is announced`() = runBlocking {
        repository.save(trip("first"), NavigationProgress("first", completedPointIds = setOf("a")))
        val before = repository.persistedChanges.value

        assertTrue(repository.delete("first"))

        assertNull(repository.get("first"))
        assertTrue(repository.persistedChanges.value > before)
        repository.saveUnresolved(trip("first"))
        assertTrue("No route or progress of the old trip comes back with its id", requireNotNull(repository.get("first")).routeNeedsRefresh)
        assertEquals(emptySet<String>(), repository.get("first")?.progress?.completedPointIds)
    }

    @Test
    fun `a record that cannot be read is counted and kept, and hides no other trip`() = runBlocking {
        repository.save(trip("old"), NavigationProgress("old", state = NavigationState.NAVIGATING))
        dao.entities["broken"] = broken("broken", "{\"schemaVersion\":2,")
        dao.entities["newer"] = broken("newer", """{"schemaVersion":3,"id":"newer"}""")

        val saved = repository.getSavedTrips()

        assertEquals(listOf("old"), saved.records.map { it.tour.storedTour.id })
        assertEquals(2, saved.unreadable)
        assertEquals("old", repository.getMostRecentInStates(setOf(NavigationState.NAVIGATING))?.storedTour?.id)
        assertEquals("new", repository.saveGenerated(trip("new")).id)
        assertNotNull(dao.entities["broken"])
        assertNotNull(dao.entities["newer"])
    }

    @Test
    fun `many trips are decoded away from the thread that asks for them`() = runBlocking {
        val decodedOn = mutableSetOf<Thread>()
        val asking = Thread.currentThread()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { decoding ->
            val classify = { _: GeoPoint -> JapanRegion.JAPAN.also { decodedOn += Thread.currentThread() } }
            val repository = TourRepository(dao, ApiHttpClient.defaultJson, classifyRegion = classify, decoding = decoding)
            repository.save(trip("ride", mode = TravelMode.TRANSIT), NavigationProgress("ride", state = NavigationState.NAVIGATING))

            assertEquals("ride", repository.getSavedTrips().records.single().tour.storedTour.id)
            assertEquals("ride", repository.getMostRecentInStates(setOf(NavigationState.NAVIGATING))?.storedTour?.id)
            assertEquals("other", repository.saveGenerated(trip("other")).id)
            repository.stopOtherTrips("other")
        }

        assertEquals(1, decodedOn.size)
        assertFalse(asking in decodedOn)
    }

    private suspend fun ids(): Set<String> = repository.getSavedTrips().records.mapTo(hashSetOf()) { it.tour.storedTour.id }

    private fun place(id: String) = PilgrimagePoint(id, "TEST_ONLY_$id", GeoPoint(35.0 + id.first().code / 1_000.0, 139.0))

    private fun trip(
        id: String,
        mode: TravelMode = TravelMode.WALK,
        points: List<PilgrimagePoint> = places,
        start: GeoPoint = GeoPoint(35.0, 139.0),
    ) = TourPlan(
        id = id, anime = Anime(7, "TEST_ONLY"), selectedPoints = points, orderedPoints = points, legs = emptyList(),
        mode = mode, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 60.0, attribution = emptyList(), initialStart = start,
    )

    private fun broken(id: String, json: String) = TourPlanEntity(
        id = id, storedTourJson = json, legacyPlanJson = null, legacyProgressJson = null,
        migrationError = null, routeNeedsRefresh = true, updatedAtEpochMillis = 5_000L,
    )
}
