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
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.ui.planner.MemoryTourDao
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Which places count as reached when a saved trip goes on. */
class SavedTourProgressTest {
    private val start = place("start", 35.0)
    private val sameSpot = place("same spot", 35.0)
    private val last = place("last", 35.2)

    @Test
    fun `a trip that begins at one of its places has reached that one and no other`() {
        val fresh = afterRestart(trip(listOf(start, sameSpot, last)), progress = null)
        assertEquals(NavigationProgress("trip", completedPointIds = setOf("start")), fresh.progressWithStart)

        val begun = NavigationProgress("trip", completedPointIds = setOf("start"), state = NavigationState.NAVIGATING)
        assertEquals(begun, afterRestart(trip(listOf(start, sameSpot, last)), begun).progressWithStart)
    }

    @Test
    fun `planned again on the way the other place at that spot is still ahead`() {
        // The route holds only what was left, so the record names the next place there as the start.
        val left = trip(listOf(start, sameSpot, last)).copy(orderedPoints = listOf(sameSpot, last))
        val onTheWay = NavigationProgress("trip", completedPointIds = setOf("start"), state = NavigationState.NAVIGATING)
        val saved = afterRestart(left, onTheWay)

        assertEquals("same spot", saved.storedTour.startPointId)
        assertEquals(onTheWay, saved.progressWithStart)
    }

    @Test
    fun `an older record says nothing of the start, which was reached first`() {
        val older = NavigationProgress("trip", completedPointIds = setOf("middle"), state = NavigationState.DWELLING)
        val saved = afterRestart(trip(listOf(start, place("middle", 35.1), last)), older)

        assertEquals(listOf("start", "middle"), saved.progressWithStart.completedPointIds.toList())
    }

    @Test
    fun `without a place at the start, or with a map app, nothing is added`() {
        val fromElsewhere = trip(listOf(sameSpot, last)).copy(initialStart = GeoPoint(34.0, 139.0))
        assertEquals(emptySet<String>(), afterRestart(fromElsewhere, progress = null).progressWithStart.completedPointIds)

        val inMapApp = afterRestart(trip(listOf(start, last)).forExternalMap(), NavigationProgress("trip"))
        assertSame(inMapApp.progress, inMapApp.progressWithStart)
    }

    private fun afterRestart(trip: TourPlan, progress: NavigationProgress?): SavedTour = runBlocking {
        val dao = MemoryTourDao()
        TourRepository(dao, ApiHttpClient.defaultJson).save(trip, progress)
        requireNotNull(TourRepository(dao, ApiHttpClient.defaultJson).get("trip"))
    }

    private fun place(id: String, latitude: Double) = PilgrimagePoint(id, "TEST_ONLY_$id", GeoPoint(latitude, 139.0))

    private fun trip(places: List<PilgrimagePoint>) = TourPlan(
        id = "trip", anime = Anime(7, "TEST_ONLY"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.SHORTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 60.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )
}
