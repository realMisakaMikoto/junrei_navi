package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.core.navigation.stoppedAt
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.repository.ConcurrentTourUpdateException
import cn.anitabi.navigator.data.repository.ProgressCommitResult
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.StoredRoutingError
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.NavigationMessageCopy
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which trip the service means when it is told to stop, which one it does not guide at all, and what it leaves on screen. */
class NavigationServiceRulesTest {
    private val trip = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b"))
    private val otherTrip = trip.copy(id = "other")
    private val lastStay = NavigationProgress("trip", legIndex = 1, completedPointIds = setOf("a", "b"), state = NavigationState.DWELLING)

    @Test
    fun `while guidance runs the position stays until a better one comes, and a trip that is over does not run`() {
        val here = trip.legs.first().from
        val before = NavigationRuntimeState(currentLocation = here, currentLocationAccuracyMeters = 8.0, errorMessage = "old")

        val onTheWay = navigationRuntimeWhileGuiding(before, trip, trip.updateAt(0, NavigationState.NAVIGATING), problem = "new")
        assertEquals(here, onTheWay.currentLocation)
        assertEquals("前往 a", onTheWay.instruction)
        assertEquals("new", onTheWay.errorMessage)
        assertTrue(onTheWay.isRunning)
        assertFalse(onTheWay.hasOldTimes)
        val missedItsTrain = trip.updateAt(0, NavigationState.NAVIGATING).copy(hasOldTimes = true)
        assertTrue(navigationRuntimeWhileGuiding(before, trip, missedItsTrain).hasOldTimes)
        assertFalse(onTheWay.isOnEarlierRide)
        val tookTheOneBefore = trip.updateAt(0, NavigationState.NAVIGATING).copy(isOnEarlierRide = true)
        assertTrue(navigationRuntimeWhileGuiding(before, trip, tookTheOneBefore).isOnEarlierRide)

        val arrived = navigationRuntimeWhileGuiding(onTheWay, trip, trip.updateAt(1, NavigationState.COMPLETED))
        assertFalse(arrived.isRunning)
        assertNull("a problem of the route does not outlast the trip", arrived.errorMessage)
    }

    @Test
    fun `that only a rough position is allowed is told as long as it holds and guidance runs`() {
        fun shownAt(state: NavigationState, isMissing: Boolean, before: NavigationRuntimeState = NavigationRuntimeState()) =
            navigationRuntimeWhileGuiding(before, trip, trip.updateAt(1, state), isExactLocationMissing = isMissing)

        val without = shownAt(NavigationState.NAVIGATING, isMissing = true)
        assertTrue(without.isExactLocationMissing)
        assertTrue("guidance goes on", without.isRunning)
        assertNull("and nothing went wrong", without.errorMessage)
        assertFalse(shownAt(NavigationState.NAVIGATING, isMissing = false, before = without).isExactLocationMissing)
        assertFalse(shownAt(NavigationState.COMPLETED, isMissing = true).isExactLocationMissing)
    }

    @Test
    fun `a look for a route is given up at the next place, and on the next ride unless it leads to a start left out`() {
        val byTrain = testTrip(TravelMode.TRANSIT, walkLeg(), rideLeg(ride("L1")), walkLeg(to = "a"))
        val onFoot = byTrain.updateAt(0, NavigationState.NAVIGATING)

        assertFalse(endsLook(byTrain, onFoot.progress, onFoot))
        assertTrue(endsLook(byTrain, onFoot.progress, byTrain.updateAt(2, NavigationState.DWELLING, reached = setOf("a"))))
        val boarded = byTrain.updateAt(1, NavigationState.NAVIGATING).copy(hasBoarded = true)
        assertTrue(endsLook(byTrain, onFoot.progress, boarded))

        val start = PilgrimagePoint("start", "start", requireNotNull(byTrain.initialStart))
        val fromAPlace = byTrain.copy(selectedPoints = listOf(start) + byTrain.selectedPoints, orderedPoints = listOf(start) + byTrain.orderedPoints)
        val leftOut = onFoot.progress.copy(isStartAStop = true)
        assertFalse(endsLook(fromAPlace, leftOut, boarded.copy(progress = boarded.progress.copy(isStartAStop = true))))
    }

    @Test
    fun `only after leaving a road route the places left may be sorted again, and not against the user`() {
        val start = PilgrimagePoint("start", "start", requireNotNull(trip.initialStart))
        val fromAPlace = trip.copy(selectedPoints = listOf(start) + trip.selectedPoints, orderedPoints = listOf(start) + trip.orderedPoints)
        val begun = NavigationProgress("trip", state = NavigationState.NAVIGATING, completedPointIds = setOf("start"))

        assertFalse(keepsOrder(fromAPlace, begun))
        assertTrue(keepsOrder(fromAPlace.copy(isOrderByHand = true), begun))
        assertTrue("a transit route is planned again after every stay", keepsOrder(fromAPlace.copy(mode = TravelMode.TRANSIT), begun))
        val ledThere = begun.copy(completedPointIds = emptySet(), isStartAStop = true)
        assertTrue(keepsOrder(fromAPlace, ledThere))
        assertFalse(keepsOrder(fromAPlace, ledThere.copy(completedPointIds = setOf("start"))))
    }

    @Test
    fun `while another road is looked for the turns of the old one are not said`() {
        val turn = NavigationSentence(shown = "左转", spoken = "左转")
        assertFalse(isWorthSaying(trip, turn, isRerouting = true))
        assertTrue(isWorthSaying(trip, turn, isRerouting = false))
        assertTrue("an arrival has happened", isWorthSaying(trip, turn.copy(isNews = true), isRerouting = true))
        assertTrue("a ride goes on until there is another", isWorthSaying(trip.copy(mode = TravelMode.TRANSIT), turn, isRerouting = true))
    }

    @Test
    fun `a trip somebody changed is loaded anew, but not without an end`() {
        val changed = ConcurrentTourUpdateException()

        assertEquals(listOf(true, true, false, false), (1..4).map { isTripChanged(changed, refusedInARow = it) })
        assertEquals(NavigationMessageCopy.NOT_STARTED, stepFailureMessage(changed))
        val full = IOException("TEST_ONLY storage is full")
        assertFalse(isTripChanged(full, refusedInARow = 1))
        assertEquals(NavigationMessageCopy.PROGRESS_NOT_SAVED, stepFailureMessage(full))
    }

    @Test
    fun `a trip that can not go on stays under way while nobody looks, and is put away where the page says why`() {
        assertTrue("the phone is in a pocket", leavesWayBack(pagesOnScreen = 0))
        assertFalse(leavesWayBack(pagesOnScreen = 1))

        val arriving = NavigationProgress("trip", state = NavigationState.ARRIVING)
        assertEquals("it can still be ended", arriving, trip.progressAfterFailure(arriving, staysUnderWay = true))
        val putAway = trip.progressAfterFailure(arriving, staysUnderWay = false)
        assertEquals(trip.stoppedAt(arriving), putAway)
        assertEquals(NavigationState.PLANNED, putAway.state)
    }

    @Test
    fun `a trip that is over with that does not say why it can not go on`() {
        val shown = NavigationRuntimeState(plan = trip, progress = lastStay, isPreparing = true)
        fun failedAt(reached: NavigationProgress) =
            navigationRuntimeAfterFailure(shown, trip, trip.progressAfterFailure(reached, staysUnderWay = false), "switch it on", TripNeed.LOCATION_SWITCH)

        val over = failedAt(lastStay)
        assertEquals(NavigationState.COMPLETED, over.progress?.state)
        assertNull("every place is reached", over.errorMessage)
        assertNull(over.needs)
        val waiting = failedAt(NavigationProgress("trip", state = NavigationState.NAVIGATING))
        assertEquals("switch it on", waiting.errorMessage)
        assertEquals(TripNeed.LOCATION_SWITCH, waiting.needs)

        val another = navigationRuntimeAfterFailure(over, null, null, "no trip")
        assertEquals("what failed was not the trip on screen", "no trip", another.errorMessage)
    }

    @Test
    fun `the app leads no trip that was planned for a map app`() = runBlocking {
        val own = savedTrip(trip, NavigationProgress("trip"), isRestarted = false)
        assertSame(own, requireGuidable(own))

        val forMapApp = savedTrip(trip.forExternalMap(), NavigationProgress("trip"), isRestarted = false)
        listOf(forMapApp, null).forEach { refused ->
            val failure = assertThrows(TripRefusedException::class.java) { requireGuidable(refused) }
            assertEquals(NavigationMessageCopy.NO_TRIP, failure.userText)
        }
        val withoutMap = own.copy(routingError = StoredRoutingError.REGION_UNRESOLVED)
        val failure = assertThrows(TripRefusedException::class.java) { requireGuidable(withoutMap) }
        assertEquals(storedRoutingErrorMessage(StoredRoutingError.REGION_UNRESOLVED), failure.userText)
    }

    @Test
    fun `the trip a service has is the one that is ended`() {
        assertEquals("trip", tripToStop(heldTourId = "trip", shown = trip, rememberedTourId = "trip"))
        assertEquals("trip", tripToStop(heldTourId = "trip", shown = otherTrip.forExternalMap(), rememberedTourId = "other"))
        assertEquals("trip", tripToStop(heldTourId = "trip", shown = null, rememberedTourId = null))
    }

    @Test
    fun `a trip that failed before a service had it is ended as well`() {
        // As after a cold start whose places have no map: nothing is remembered then.
        assertEquals("trip", tripToStop(heldTourId = null, shown = trip, rememberedTourId = null))
        assertEquals("trip", tripToStop(heldTourId = null, shown = trip, rememberedTourId = "other"))
        assertEquals("other", tripToStop(heldTourId = null, shown = null, rememberedTourId = "other"))
    }

    @Test
    fun `nothing is ended without a trip, nor a trip that a map app guides`() {
        assertNull(tripToStop(heldTourId = null, shown = null, rememberedTourId = null))
        assertNull(tripToStop(heldTourId = null, shown = trip.forExternalMap(), rememberedTourId = "trip"))
    }

    @Test
    fun `a service that goes takes only its own trip off the road`() {
        val running = NavigationRuntimeState(plan = trip, isRunning = true, isRerouting = true, isPreparing = true, errorMessage = "why")

        assertEquals(NavigationRuntimeState(plan = trip, errorMessage = "why"), navigationRuntimeAfterServiceEnded(running, "trip"))
        assertSame("Another service has taken up this one", running, navigationRuntimeAfterServiceEnded(running, "other"))
        assertSame(running, navigationRuntimeAfterServiceEnded(running, null))

        val nothingShown = NavigationRuntimeState(isPreparing = true)
        assertEquals(NavigationRuntimeState(), navigationRuntimeAfterServiceEnded(nothingShown, "trip"))
    }

    @Test
    fun `no turn is ahead any more once nobody follows the way`() {
        val running = NavigationRuntimeState(plan = trip, instruction = "120 米后，左转", isRunning = true)
        assertEquals("", navigationRuntimeAfterServiceEnded(running, "trip").instruction)

        val stopped = NavigationRuntimeState(plan = trip, instruction = NavigationMessageCopy.STOPPED)
        assertEquals("what was said of its end stays", stopped, navigationRuntimeAfterServiceEnded(stopped, "trip"))
    }

    @Test
    fun `no trip is still being ended once its service is gone`() {
        val over = NavigationRuntimeState(plan = trip, progress = NavigationProgress("trip", state = NavigationState.COMPLETED))

        // The tap on the button came while the trip ended by itself.
        assertEquals(over, navigationRuntimeAfterServiceEnded(over.copy(instruction = NavigationMessageCopy.STOPPING), "trip"))
        val finished = over.copy(instruction = NavigationCopy.FINISHED)
        assertEquals("how it ended stays", finished, navigationRuntimeAfterServiceEnded(finished, "trip"))
    }

    @Test
    fun `a trip that another one takes over from is not begun again when the app is next opened`() = runBlocking {
        val dao = MemoryTourDao()
        val repository = TourRepository(dao, ApiHttpClient.defaultJson)
        repository.save(trip, NavigationProgress("trip", completedPointIds = setOf("a"), state = NavigationState.NAVIGATING))
        repository.save(otherTrip)

        putAwayOtherTrips(repository, "other")
        repository.save(otherTrip, NavigationProgress("other", completedPointIds = setOf("a", "b"), state = NavigationState.COMPLETED))

        val nextStart = TourRepository(dao, ApiHttpClient.defaultJson)
        assertNull(loadNavigationRecoveryCandidate(storedActiveTourId = null, nextStart))
        assertEquals(NavigationState.PLANNED, nextStart.get("trip")?.progress?.state)
    }

    @Test
    fun `a trip closed during its last stay is shown as finished when the app is opened again`() = runBlocking {
        val dao = MemoryTourDao()
        TourRepository(dao, ApiHttpClient.defaultJson).save(trip, lastStay)
        val nextStart = TourRepository(dao, ApiHttpClient.defaultJson)
        val saved = requireNotNull(loadNavigationRecoveryCandidate("trip", nextStart))
        val preparing = navigationRuntimeWhilePreparing(NavigationRuntimeState(), saved.plan, saved.progress)

        assertTrue(saved.hasNothingLeft)
        assertEquals("nothing to call the user back for", NavigationBootRestoreAction.IGNORE, navigationBootRestoreAction(saved))
        val shown = navigationRuntimeAfterStop(preparing, "trip", nextStart.stopTrip("trip"))
        val over = lastStay.copy(state = NavigationState.COMPLETED)
        assertEquals(NavigationRuntimeState(plan = saved.plan, progress = over, instruction = NavigationCopy.FINISHED), shown)
        assertNull(loadNavigationRecoveryCandidate(storedActiveTourId = null, nextStart))
    }

    @Test
    fun `a trip goes on as long as it leads anywhere or its last stay can be told from its route`() = runBlocking {
        val roundTrip = testTrip(TravelMode.WALK, walkLeg(to = "a"), walkLeg(to = "b"), walkLeg())
        val onTheWay = lastStay.copy(legIndex = 0, completedPointIds = setOf("a"))

        assertFalse(savedTrip(trip, onTheWay, isRestarted = true).hasNothingLeft)
        assertFalse(savedTrip(roundTrip, lastStay, isRestarted = true).hasNothingLeft)
        assertFalse(savedTrip(trip, lastStay, isRestarted = false).hasNothingLeft)
        assertFalse(savedTrip(trip.forExternalMap(), lastStay, isRestarted = true).hasNothingLeft)
        assertTrue(savedTrip(trip, lastStay.copy(state = NavigationState.ENDED), isRestarted = false).hasNothingLeft)
    }

    @Test
    fun `a full storage does not keep the next trip from beginning`() = runBlocking {
        val dao = MemoryTourDao()
        val repository = TourRepository(dao, ApiHttpClient.defaultJson)
        repository.save(trip, NavigationProgress("trip", state = NavigationState.NAVIGATING))
        dao.failWrites = true

        putAwayOtherTrips(repository, "other")

        assertEquals(NavigationState.NAVIGATING, repository.get("trip")?.progress?.state)
    }

    @Test
    fun `an ended trip says that it waits, and one with nothing left that everything is reached`() {
        val here = GeoPoint(35.1, 139.1)
        val stopping = NavigationRuntimeState(
            plan = trip, currentLocation = here, instruction = NavigationMessageCopy.STOPPING, remainingDistanceMeters = 90.0,
        )
        fun wordsAfter(state: NavigationState): String {
            val progress = NavigationProgress("trip", completedPointIds = setOf("a"), state = state)
            val shown = navigationRuntimeAfterStop(stopping, "trip", ProgressCommitResult(trip, progress))
            val words = shown.instruction
            assertEquals(NavigationRuntimeState(plan = trip, progress = progress, currentLocation = here, instruction = words), shown)
            return words
        }

        assertEquals(NavigationMessageCopy.STOPPED, wordsAfter(NavigationState.PLANNED))
        assertEquals(NavigationCopy.FINISHED, wordsAfter(NavigationState.COMPLETED))
        assertEquals(NavigationCopy.ENDED, wordsAfter(NavigationState.ENDED))
    }

    @Test
    fun `a trip deleted meanwhile leaves nothing on screen, and another trip stays`() {
        val shown = NavigationRuntimeState(plan = trip, instruction = NavigationMessageCopy.STOPPING)

        assertEquals(NavigationRuntimeState(), navigationRuntimeAfterStop(shown, "trip", stopped = null))
        assertSame(shown, navigationRuntimeAfterStop(shown, "other", ProgressCommitResult(otherTrip, NavigationProgress("other"))))
    }

    /** The trip as it is read again. A restart takes its route away, which is never stored. */
    private suspend fun savedTrip(trip: TourPlan, progress: NavigationProgress, isRestarted: Boolean): SavedTour {
        val dao = MemoryTourDao()
        val repository = TourRepository(dao, ApiHttpClient.defaultJson)
        repository.save(trip, progress)
        return requireNotNull((if (isRestarted) TourRepository(dao, ApiHttpClient.defaultJson) else repository).get(trip.id))
    }
}
