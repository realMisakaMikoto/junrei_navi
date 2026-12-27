package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.jointWorkOf
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.copy.RouteErrorCopy
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import cn.anitabi.navigator.ui.planner.PlanningClock
import cn.anitabi.navigator.ui.planner.RecordedRoutes
import cn.anitabi.navigator.ui.planner.placesNorthOf
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changing the later places of a trip while the user goes on with it. */
@OptIn(ExperimentalCoroutinesApi::class)
class LaterStopsEditorTest {
    private val routes = RecordedRoutes()
    private val dao = MemoryTourDao()
    private val repository = TourRepository(dao, ApiHttpClient.defaultJson)
    private val planner = TourPlanner(
        roadProvider = routes,
        transitProvider = routes,
        classifyTerritory = { TerritoryRegion.OTHER },
        regionDataVersion = { "TEST_ONLY-region-v1" },
    )
    private val guidance = FakeGuidance()
    private var isOffline = false
    private var measuring: CoroutineDispatcher = Dispatchers.Default
    private val clock = PlanningClock(Clock.fixed(NOW, ZoneId.of("Asia/Tokyo"))) { TerritoryRegion.MAINLAND_CHINA }
    private val editor by lazy { LaterStopsEditor(repository, planner, guidance, clock, measuring) { isOffline } }

    private val places = placesNorthOf(1.0, "first", "second", "third", "fourth")
    private val plan = walkTo(places)
    private val onTheWay = NavigationProgress(plan.id, state = NavigationState.NAVIGATING)

    @After
    fun forgetTheTrip() = NavigationRuntime.set(NavigationRuntimeState())

    @Test
    fun `a turn made while the new way is looked up does not refuse the change`() = runTest {
        val turned = onTheWay.copy(stepIndex = 3)
        begin()
        editor.move(index = 2, delta = -2)

        saveWhile { goOn(turned) }

        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("first", "fourth", "second", "third"), keptOrder())
        val running = NavigationRuntime.state.value
        assertEquals("guidance has the new way", keptOrder(), running.plan?.orderedPoints?.map { it.id })
        assertEquals("and stays where the user is", turned, running.progress)
        assertTrue(running.isRunning)
    }

    @Test
    fun `a train that turns out to be late meanwhile does not refuse the change`() = runTest {
        fun at(minute: Int) = "2026-12-22T10:%02d:00+09:00".format(minute)
        fun byTrain(late: Int) = plan.copy(
            legs = plan.legs.mapIndexed { index, leg ->
                val train = TransitLegDetails("TRAIN", scheduledDepartureTime = at(10), departureTime = at(10 + late), arrivalTime = at(30 + late))
                if (index == 0) leg.copy(mode = TravelMode.TRANSIT, transit = train) else leg
            },
        )
        begin(byTrain(late = 0))
        editor.move(index = 2, delta = -2)

        saveWhile {
            val late = byTrain(late = 5)
            assertTrue(repository.saveActiveEditIfCurrent(byTrain(late = 0), onTheWay, late, onTheWay))
            NavigationRuntime.update { it.copy(plan = late) }
        }

        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("first", "fourth", "second", "third"), keptOrder())
        assertEquals(at(15), NavigationRuntime.state.value.plan?.legs?.first()?.transit?.departureTime)
    }

    @Test
    fun `a trip of several works says how many are left when a place is taken out`() = runTest {
        val works = listOf(Anime(1, "TEST_ONLY_A"), Anime(2, "TEST_ONLY_B"), Anime(3, "TEST_ONLY_C"))
        val ofThree = places.zip(works + works.first()) { place, work -> place.copy(id = "${work.subjectId}::${place.id}", name = "《${work.name}》· ${place.name}") }
        begin(walkTo(ofThree).copy(anime = jointWorkOf(works)))

        editor.remove("2::second")
        editor.save()

        assertEquals("《TEST_ONLY_A》等 2 部作品", NavigationRuntime.state.value.plan?.anime?.nameCn)
        assertEquals("《TEST_ONLY_A》等 2 部作品", repository.get(plan.id)?.plan?.anime?.nameCn)
    }

    @Test
    fun `a place reached meanwhile refuses the change, and saving again is all there is to do`() = runTest {
        val headingForSecond = onTheWay.copy(legIndex = 1, completedPointIds = setOf("first"))
        begin()
        editor.move(index = 2, delta = -2)

        saveWhile { goOn(headingForSecond) }

        val refused = editor.state.value
        assertEquals(NavigationMessageCopy.EDIT_REFUSED, refused.errorMessage)
        assertFalse(refused.isSaving)
        assertEquals("the place ahead is locked now", listOf("fourth", "third"), refused.futurePoints.map { it.id })
        assertEquals(setOf("first", "second"), refused.lockedPointIds)
        assertEquals(places.map { it.id }, keptOrder())

        editor.save()

        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("first", "second", "fourth", "third"), keptOrder())
        assertEquals(headingForSecond, NavigationRuntime.state.value.progress)
    }

    @Test
    fun `a list opened before a place was reached is brought up to date instead of failing for good`() = runTest {
        begin()
        editor.remove("fourth")
        goOn(onTheWay.copy(legIndex = 1, completedPointIds = setOf("first")))

        editor.save()

        assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
        assertEquals(listOf("third"), editor.state.value.futurePoints.map { it.id })
        editor.save()
        assertEquals(listOf("first", "second", "third"), keptOrder())
    }

    @Test
    fun `the place headed for stays in the trip when the way leads to the start first after all`() = runTest {
        // The user set out somewhere else, and the way to the first place is still being looked up.
        val fromTheFirst = plan.copy(initialStart = places[0].coordinate, legs = plan.legs.drop(1))
        begin(fromTheFirst, progress = onTheWay.copy(isStartAStop = true))
        editor.move(index = 1, delta = -1)
        assertEquals("heading for the second", listOf("fourth", "third"), listed())
        goOnBy("first", "second", "third", "fourth")

        editor.save()

        assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
        assertEquals("the second comes later now", listOf("second", "fourth", "third"), listed())
        assertEquals(places.map { it.id }, keptOrder())
        editor.save()
        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("first", "second", "fourth", "third"), keptOrder())
    }

    @Test
    fun `the place headed for stays in the trip when a new route puts another one first`() = runTest {
        begin()
        editor.move(index = 1, delta = 1)
        goOnBy("third", "first", "second", "fourth")

        editor.save()

        assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
        assertEquals(listOf("first", "second", "fourth"), listed())
        editor.save()
        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("third", "first", "second", "fourth"), keptOrder())
    }

    @Test
    fun `the place headed for stays in the trip when a new route comes while the list is saved`() = runTest {
        begin()
        editor.move(index = 2, delta = -2)

        saveWhile { goOnBy("third", "first", "second", "fourth") }

        assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
        assertEquals(listOf("first", "fourth", "second"), listed())
        editor.save()
        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("third", "first", "fourth", "second"), keptOrder())
    }

    @Test
    fun `an order nobody touched is the one of the new route, whatever was taken out`() = runTest {
        for (takenOut in listOf(null, "second", "third", "fourth")) {
            val left = listOf("fourth", "second", "first") - setOfNotNull(takenOut)
            begin()
            takenOut?.let(editor::remove)
            goOnBy("third", "fourth", "second", "first")

            editor.save()

            assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
            assertEquals("$takenOut taken out", left, listed())
            editor.save()
            assertFalse(editor.state.value.isOpen)
            assertEquals(listOf("third") + left, keptOrder())
            assertFalse("the app may sort them again", kept().isOrderByHand)
        }
    }

    @Test
    fun `later places that have another order by now are shown before they are saved`() = runTest {
        begin()
        editor.remove("third")
        goOnBy("first", "fourth", "third", "second")

        editor.save()

        assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
        assertEquals(listOf("fourth", "second"), listed())
        assertEquals("nothing was looked up", 0, routes.requests)
        editor.save()
        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf("first", "fourth", "second"), keptOrder())
        assertFalse(kept().isOrderByHand)
    }

    @Test
    fun `an order the user made is saved as they see it, whatever a new route made of the rest`() = runTest {
        begin()
        editor.move(index = 1, delta = 1)
        goOnBy("first", "fourth", "third", "second")

        editor.save()

        assertFalse("there is nothing new to look at", editor.state.value.isOpen)
        assertEquals(listOf("first", "second", "fourth", "third"), keptOrder())
        assertTrue(kept().isOrderByHand)
    }

    @Test
    fun `a place added stays behind the others, or where the user moved it, when a new route comes`() = runTest {
        val added = PilgrimagePoint("added", "Added", GeoPoint(1.05, 139.0))
        suspend fun listedOnNewRoute(moveIt: () -> Unit): List<String> {
            begin(plan.copy(endPolicy = EndPolicy.FIXED), available = listOf(added))
            editor.add("added")
            moveIt()
            goOnBy("third", "second", "first", "fourth")
            editor.save()
            return listed()
        }

        assertEquals("the end stays last", listOf("second", "first", "added", "fourth"), listedOnNewRoute { })
        editor.save()
        assertEquals(listOf("third", "second", "first", "added", "fourth"), keptOrder())
        assertEquals(listOf("first", "added", "second", "fourth"), listedOnNewRoute { editor.move(index = 2, delta = -2) })
        editor.save()
        assertEquals(listOf("third", "first", "added", "second", "fourth"), keptOrder())
    }

    @Test
    fun `a place taken out that is the next one by now is told, not passed over`() = runTest {
        val staying = onTheWay.copy(completedPointIds = setOf("first"), state = NavigationState.DWELLING, dwellingUntilEpochMillis = 1L)
        begin(progress = staying)
        editor.remove("second")
        goOn(onTheWay.copy(legIndex = 1, completedPointIds = setOf("first")))

        editor.save()

        assertTrue(editor.state.value.isOpen)
        assertEquals(NavigationMessageCopy.EDIT_REFUSED, editor.state.value.errorMessage)
        assertEquals("what can still be changed", listOf("third", "fourth"), listed())
        editor.save()
        assertFalse(editor.state.value.isOpen)
        assertEquals("guidance leads there, so it stays", places.map { it.id }, keptOrder())
    }

    @Test
    fun `with the chosen end ahead nobody is told to try again`() = runTest {
        val added = PilgrimagePoint("added", "Added", GeoPoint(1.05, 139.0))
        val reached = setOf("first", "second", "third")
        val staying = onTheWay.copy(legIndex = 2, completedPointIds = reached, state = NavigationState.DWELLING, dwellingUntilEpochMillis = 1L)
        begin(plan.copy(endPolicy = EndPolicy.FIXED), available = listOf(added), progress = staying)
        editor.add("added")
        assertEquals(listOf("added", "fourth"), listed())
        goOn(onTheWay.copy(legIndex = 3, completedPointIds = reached))

        editor.save()

        assertEquals(NavigationMessageCopy.EDIT_CLOSED, editor.state.value.errorMessage)
        assertEquals(places.map { it.id }, keptOrder())
        assertEquals("nothing was looked up", 0, routes.requests)
    }

    @Test
    fun `a trip that ended or was stopped meanwhile can not be changed any more`() = runTest {
        for (state in listOf(NavigationState.ENDED, NavigationState.PLANNED)) {
            begin()
            editor.remove("fourth")
            NavigationRuntime.update { it.copy(progress = onTheWay.copy(state = state), isRunning = false) }

            editor.save()

            assertEquals(NavigationMessageCopy.EDIT_CLOSED, editor.state.value.errorMessage)
            assertTrue(editor.state.value.isOpen)
            assertEquals(places.map { it.id }, keptOrder())
            assertEquals("nothing was looked up", 0, routes.requests)
        }
    }

    @Test
    fun `rides to later stops are looked up by the clock the places keep, whatever the phone shows`() = runTest {
        begin(plan.copy(mode = TravelMode.TRANSIT))
        editor.move(index = 2, delta = -2)

        editor.save()

        val leavingTheFirst = NOW.plusSeconds(60L + plan.dwellMinutes * 60L)
        assertEquals(leavingTheFirst.atOffset(ZoneOffset.ofHours(8)), OffsetDateTime.parse(routes.journeys.first().departureTime))
    }

    @Test
    fun `guidance that does not take the change over is stopped, and the trip says how to go on`() = runTest {
        guidance.answer = { TourReloadResult.FAILED }
        begin()
        editor.remove("third")

        saveWhile { goOn(onTheWay.copy(stepIndex = 1)) }

        assertFalse(editor.state.value.isOpen)
        assertEquals(listOf(plan.id), guidance.stopped)
        assertEquals(listOf("first", "second", "fourth"), keptOrder())
        val stopped = NavigationRuntime.state.value
        assertEquals(NavigationMessageCopy.EDIT_SAVED_STOPPED, stopped.errorMessage)
        assertEquals("said once", "", stopped.instruction)
        assertEquals(keptOrder(), stopped.plan?.orderedPoints?.map { it.id })
        assertFalse(stopped.isRunning)
    }

    @Test
    fun `a change that leaves no place ahead is kept, though the trip ends with it`() = runTest {
        // The app was opened again during the stay at the second place, so no leg leads there any more.
        val rest = plan.copy(orderedPoints = places.drop(2), legs = plan.legs.drop(2))
        val stay = NavigationProgress(plan.id, -1, completedPointIds = setOf("first", "second"), state = NavigationState.DWELLING, dwellingUntilEpochMillis = 1L)
        guidance.answer = { changed ->
            val saved = requireNotNull(repository.get(changed.id))
            assertNull(repository.readyToGuide(saved) { _, _ -> error("There is no way to look for") })
            val ended = repository.stopTrip(changed.id)
            NavigationRuntime.update { navigationRuntimeAfterStop(it, changed.id, ended) }
            TourReloadResult.FAILED
        }
        begin(rest, progress = stay)
        editor.remove("third")
        editor.remove("fourth")

        editor.save()

        assertEquals(ActiveTourEditUiState(), editor.state.value)
        assertEquals(emptyList<String>(), guidance.stopped)
        assertEquals(NavigationState.COMPLETED, repository.get(plan.id)?.progress?.state)
        assertEquals(listOf("first", "second"), keptOrder())
    }

    @Test
    fun `another command that has the trip now goes on with what was saved`() = runTest {
        for (result in listOf(TourReloadResult.SUPERSEDED, TourReloadResult.TIMED_OUT)) {
            guidance.answer = { result }
            begin()
            editor.remove("third")

            editor.save()

            assertEquals(ActiveTourEditUiState(), editor.state.value)
            assertEquals(emptyList<String>(), guidance.stopped)
            assertEquals(listOf("first", "second", "fourth"), keptOrder())
        }
    }

    @Test
    fun `a failure is told in plain words and keeps the list`() = runTest {
        begin()
        editor.move(index = 2, delta = -2)
        val changed = editor.state.value.futurePoints
        isOffline = true
        routes.failure = ApiException.Network(IOException("TEST_ONLY offline"))
        editor.save()
        assertEquals(RouteErrorCopy.OFFLINE, editor.state.value.errorMessage)

        routes.failure = null
        dao.failWrites = true
        editor.save()
        assertEquals(RouteErrorCopy.NOT_SAVED, editor.state.value.errorMessage)
        assertEquals(changed, editor.state.value.futurePoints)
        assertFalse(editor.state.value.isSaving)
    }

    @Test
    fun `a fixed end stays last whatever is added or moved`() = runTest {
        val added = PilgrimagePoint("added", "Added", GeoPoint(1.05, 139.0))
        begin(plan.copy(endPolicy = EndPolicy.FIXED), available = listOf(added))
        val order = { editor.state.value.futurePoints.map { it.id } }

        editor.add("added")
        assertEquals(listOf("second", "third", "added", "fourth"), order())
        editor.move(index = 2, delta = 1)
        editor.move(index = 3, delta = -1)
        editor.remove("fourth")
        assertEquals(listOf("second", "third", "added", "fourth"), order())
        editor.move(index = 0, delta = 2)
        editor.remove("third")
        assertEquals(listOf("added", "second", "fourth"), order())
        assertEquals("a place taken out can come back", listOf("third"), editor.state.value.addablePoints.map { it.id })
    }

    @Test
    fun `a place taken out and put back is the one the trip has, however the work names it now`() = runTest {
        val sameUnderItsWork = places[2].copy(name = "《TEST_ONLY》· third")
        begin(available = listOf(sameUnderItsWork))
        editor.remove("third")
        editor.add("third")

        editor.save()

        assertNull(editor.state.value.errorMessage)
        assertEquals(listOf("first", "second", "fourth", "third"), keptOrder())
    }

    @Test
    fun `what was opened for one trip never changes another`() = runTest {
        begin()
        editor.remove("fourth")
        val next = walkTo(placesNorthOf(2.0, "one", "two", "three")).copy(id = "next")
        val underWay = onTheWay.copy(tourId = next.id)
        repository.save(next, underWay)
        repository.noteRuntimeProgress(underWay)
        NavigationRuntime.set(NavigationRuntimeState(plan = next, progress = underWay, isRunning = true))

        editor.save()

        assertEquals(NavigationMessageCopy.EDIT_CLOSED, editor.state.value.errorMessage)
        assertEquals(next, NavigationRuntime.state.value.plan)
        assertEquals(next, repository.get(next.id)?.plan)
        assertEquals("nothing was looked up", 0, routes.requests)
    }

    @Test
    fun `a list closed while it is saved stays closed whatever becomes of it`() = runTest {
        begin()
        editor.move(index = 2, delta = -2)
        saveWhile {
            editor.close()
            goOn(onTheWay.copy(legIndex = 1, completedPointIds = setOf("first")))
        }
        assertEquals("refused, and nobody is there to read it", ActiveTourEditUiState(), editor.state.value)

        begin()
        editor.move(index = 2, delta = -2)
        saveWhile { editor.close() }
        assertEquals(ActiveTourEditUiState(), editor.state.value)
        assertEquals("what was asked for is kept", listOf("first", "fourth", "second", "third"), keptOrder())
    }

    @Test
    fun `a list that is being saved is not ended by one that was closed before`() = runTest {
        val next = walkTo(placesNorthOf(2.0, "one", "two", "three", "four")).copy(id = "next")
        val answer = CompletableDeferred<Unit>()
        lateinit var savingNext: Job
        begin()
        editor.move(index = 2, delta = -2)
        saveWhile {
            editor.close()
            begin(next, progress = onTheWay.copy(tourId = next.id))
            editor.move(index = 2, delta = -2)
            routes.gate = answer
            savingNext = launch { editor.save() }
            runCurrent()
        }
        assertEquals("next", editor.state.value.tourId)
        assertTrue("its own way is still looked up", editor.state.value.isSaving)

        routes.failure = ApiException.Network(IOException("TEST_ONLY offline"))
        isOffline = true
        answer.complete(Unit)
        savingNext.join()
        assertEquals(RouteErrorCopy.OFFLINE, editor.state.value.errorMessage)
        assertFalse(editor.state.value.isSaving)
    }

    @Test
    fun `nothing changes in a list while it is saved`() = runTest {
        begin()
        editor.move(index = 2, delta = -2)
        val sent = editor.state.value.futurePoints
        saveWhile {
            editor.remove("fourth")
            editor.move(index = 0, delta = 1)
            assertEquals(sent, editor.state.value.futurePoints)
        }
        assertEquals(listOf("first", "fourth", "second", "third"), keptOrder())
    }

    @Test
    fun `the places have the numbers of the map, also after the way was planned again`() = runTest {
        begin()
        assertEquals("heading for the first", 2, editor.state.value.firstNumber)

        val left = plan.copy(orderedPoints = places.drop(2), legs = plan.legs.drop(2))
        val headingForThird = onTheWay.copy(completedPointIds = setOf("first", "second"))
        begin(left, progress = headingForThird)
        assertEquals(listOf("fourth"), editor.state.value.futurePoints.map { it.id })
        assertEquals(4, editor.state.value.firstNumber)

        editor.remove("fourth")
        editor.add("fourth")
        assertEquals("whatever is done to the list", 4, editor.state.value.firstNumber)
    }

    @Test
    fun `places to add are offered from the nearest to the way ahead on`() = runTest {
        val far = PilgrimagePoint("far", "Far", GeoPoint(9.0, 139.0))
        val beside = PilgrimagePoint("beside", "Beside", GeoPoint(1.025, 139.001))
        val near = PilgrimagePoint("near", "Near", GeoPoint(1.025, 139.01))
        begin(available = listOf(far, near, beside))

        assertEquals(listOf("beside", "near", "far"), editor.state.value.addablePoints.map { it.id })
        val meters = requireNotNull(editor.state.value.metersFromRoute)
        assertEquals(111.0, requireNotNull(meters["beside"]), 1.0)
        assertEquals(1_112.0, requireNotNull(meters["near"]), 2.0)

        editor.remove("third")
        val offered = editor.state.value.addablePoints.map { it.id }
        assertEquals("a place taken out lies on the way", listOf("third", "beside", "near", "far"), offered)
    }

    @Test
    fun `the list is there at once, and the places to add follow when they are in their order`() = runTest {
        measuring = StandardTestDispatcher(testScheduler)
        val far = PilgrimagePoint("far", "Far", GeoPoint(9.0, 139.0))
        val opening = launch(UnconfinedTestDispatcher(testScheduler)) { begin(available = listOf(far)) }
        assertEquals(listOf("second", "third", "fourth"), editor.state.value.futurePoints.map { it.id })
        assertNull("nobody knows yet how far they lie", editor.state.value.metersFromRoute)

        editor.remove("third")
        opening.join()

        assertEquals("what was done meanwhile stays", listOf("second", "fourth"), editor.state.value.futurePoints.map { it.id })
        assertEquals(listOf("third", "far"), editor.state.value.addablePoints.map { it.id })
        assertEquals(setOf("second", "third", "fourth", "far"), editor.state.value.metersFromRoute?.keys)
    }

    @Test
    fun `a list closed before the places are in their order stays closed`() = runTest {
        measuring = StandardTestDispatcher(testScheduler)
        val opening = launch(UnconfinedTestDispatcher(testScheduler)) { begin() }
        assertTrue(editor.state.value.isOpen)
        editor.close()
        opening.join()
        assertEquals(ActiveTourEditUiState(), editor.state.value)
    }

    private suspend fun begin(
        started: TourPlan = plan,
        available: List<PilgrimagePoint> = emptyList(),
        progress: NavigationProgress = onTheWay,
    ) {
        repository.save(started, progress)
        repository.noteRuntimeProgress(progress)
        NavigationRuntime.set(NavigationRuntimeState(plan = started, progress = progress, isRunning = true))
        editor.open(available)
    }

    /** What the running guidance does with a step forward. */
    private suspend fun goOn(progress: NavigationProgress) {
        val before = requireNotNull(NavigationRuntime.state.value.progress)
        repository.noteRuntimeProgress(progress)
        NavigationRuntime.update { it.copy(progress = progress) }
        repository.saveProgressOnLatestPlan(requireNotNull(NavigationRuntime.state.value.plan), before, progress)
    }

    /** What the running guidance does with a new route through the places that are left. */
    private suspend fun goOnBy(vararg stops: String) {
        val running = NavigationRuntime.state.value
        val old = requireNotNull(running.plan)
        val before = requireNotNull(running.progress)
        val order = stops.map { id -> places.first { it.id == id } }
        val route = old.copy(orderedPoints = order, legs = walkTo(order).legs)
        val progress = before.copy(legIndex = 0, stepIndex = 0, state = NavigationState.NAVIGATING)
        assertTrue("the route is taken", repository.saveActiveEditIfCurrent(old, before, route, progress))
        repository.noteRuntimeProgress(progress)
        NavigationRuntime.update { it.copy(plan = route, progress = progress) }
    }

    private suspend fun TestScope.saveWhile(somethingHappens: suspend () -> Unit) {
        val gate = CompletableDeferred<Unit>().also { routes.gate = it }
        val saving = launch { editor.save() }
        runCurrent()
        assertTrue("the way is being looked up", editor.state.value.isSaving)
        somethingHappens()
        gate.complete(Unit)
        saving.join()
    }

    private fun listed(): List<String> = editor.state.value.futurePoints.map { it.id }

    private suspend fun kept(): TourPlan = requireNotNull(repository.get(plan.id)).plan

    private suspend fun keptOrder(): List<String> = kept().orderedPoints.map { it.id }

    private fun walkTo(stops: List<PilgrimagePoint>): TourPlan {
        val start = GeoPoint(1.0, 139.0)
        return TourPlan(
            id = "tour",
            anime = Anime(1, "TEST_ONLY"),
            selectedPoints = stops,
            orderedPoints = stops,
            legs = (listOf(start) + stops.map { it.coordinate }).zipWithNext().mapIndexed { index, (from, to) ->
                TourLeg(
                    from = from,
                    to = to,
                    mode = TravelMode.WALK,
                    geometry = listOf(from, to),
                    steps = emptyList(),
                    distanceMeters = 100.0,
                    durationSeconds = 60.0,
                    source = "TEST_ONLY",
                    destinationPointId = stops[index].id,
                )
            },
            mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 240.0,
            attribution = emptyList(),
            initialStart = start,
        )
    }

    /** Loads what is saved, as the service does. */
    private inner class FakeGuidance : RunningGuidance {
        val stopped = mutableListOf<String>()
        var answer: suspend (TourPlan) -> TourReloadResult = { changed ->
            val saved = requireNotNull(repository.get(changed.id))
            NavigationRuntime.update { it.copy(plan = saved.plan, progress = saved.progress, isRunning = true) }
            TourReloadResult.RELOADED
        }

        override suspend fun reload(plan: TourPlan): TourReloadResult = answer(plan)
        override fun activeTourId(): String = plan.id
        override fun stop(plan: TourPlan) {
            stopped += plan.id
        }
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-22T01:00:00Z")
    }
}
