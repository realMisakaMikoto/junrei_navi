package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRecoveryTest {
    @Test
    fun `a trip leads on until every place is reached and to its start after that`() {
        val trip = trip(EndPolicy.OPEN)

        assertTrue(trip.hasWayLeft(emptySet()))
        assertTrue(trip.hasWayLeft(setOf("a")))
        assertFalse(trip.hasWayLeft(setOf("a", "b")))
        assertFalse(trip.copy(endPolicy = EndPolicy.FIXED).hasWayLeft(setOf("a", "b")))
        assertTrue(trip.copy(endPolicy = EndPolicy.RETURN_TO_START).hasWayLeft(setOf("a", "b")))
    }

    private fun trip(endPolicy: EndPolicy): TourPlan {
        val places = listOf("a", "b").map { PilgrimagePoint(it, it, GeoPoint(35.0, 139.0)) }
        return TourPlan(
            id = "trip", anime = Anime(1, "作品"), selectedPoints = places, orderedPoints = places, legs = emptyList(),
            mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = endPolicy, estimatedDurationSeconds = 0.0,
            attribution = emptyList(),
        )
    }
}
