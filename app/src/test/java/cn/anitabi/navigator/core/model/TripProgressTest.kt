package cn.anitabi.navigator.core.model

import org.junit.Assert.assertEquals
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
}
