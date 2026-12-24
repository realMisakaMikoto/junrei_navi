package cn.anitabi.navigator.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripProgressTest {
    private val anime = Anime(subjectId = 1, name = "TEST")
    private val places = listOf("a", "b", "c").mapIndexed { index, id ->
        PilgrimagePoint(id = id, name = id, coordinate = GeoPoint(35.0 + index, 139.0))
    }
    private val plan = TourPlan(
        id = "tour", anime = anime, selectedPoints = places, orderedPoints = places, legs = emptyList(),
        mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0, attribution = emptyList(), initialStart = places.first().coordinate,
    )

    @Test fun `counts the reached places of the trip`() {
        assertEquals(0, plan.reachedCount(null))
        assertEquals(2, plan.reachedCount(NavigationProgress("tour", completedPointIds = setOf("a", "c"))))
    }

    @Test fun `an id that is no longer a place of the trip does not count`() {
        val progress = NavigationProgress("tour", completedPointIds = setOf("a", "removed"))
        assertEquals(1, plan.reachedCount(progress))
        assertEquals(1, StoredTourV2.from(plan, progress).reachedCount())
    }

    @Test fun `places reached before a new route stay in the list, in the order they were reached`() {
        val (a, b, c) = places
        assertEquals(places, plan.placesInOrder(emptySet()))
        assertEquals("Reached on the present route", places, plan.placesInOrder(setOf("a")))
        val replanned = plan.copy(orderedPoints = listOf(b))
        assertEquals(listOf(c, a, b), replanned.placesInOrder(linkedSetOf("c", "removed", "a")))
    }

    @Test fun `a trip has begun once a place besides the one it starts at is reached`() {
        assertTrue(StoredTourV2.from(plan, null).isUnstarted)
        assertTrue("Guidance counts the start by itself", StoredTourV2.from(plan, reached("a")).isUnstarted)
        assertFalse(StoredTourV2.from(plan, reached("a", "b")).isUnstarted)
    }

    @Test fun `a map app leads to the start too, so reaching it begins the trip`() {
        val guidedElsewhere = plan.forExternalMap(ExternalMapApp.GOOGLE_MAPS)
        assertTrue(StoredTourV2.from(guidedElsewhere, null).isUnstarted)
        assertFalse(StoredTourV2.from(guidedElsewhere, reached("a")).isUnstarted)
    }

    @Test fun `so does a trip whose user set out somewhere else than at its start`() {
        val led = NavigationProgress("tour", isStartAStop = true)
        assertTrue(StoredTourV2.from(plan, led).isUnstarted)
        assertFalse(StoredTourV2.from(plan, led.copy(completedPointIds = setOf("a"))).isUnstarted)
        assertEquals(led, StoredTourV2.from(plan, led).toNavigationProgress())
    }

    private fun reached(vararg places: String) =
        NavigationProgress("tour", completedPointIds = places.toSet(), state = NavigationState.PLANNED)
}
