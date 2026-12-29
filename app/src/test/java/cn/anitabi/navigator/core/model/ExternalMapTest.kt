package cn.anitabi.navigator.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalMapTest {
    private val points = (1..3).map { PilgrimagePoint("point-$it", "Point $it", GeoPoint(35.0 + it, 139.0)) }
    private val elsewhere = GeoPoint(34.0, 139.0)

    @Test
    fun `each stop gets a leg and nothing in it pretends to be a route`() {
        val plan = plan().forExternalMap()

        assertEquals(ExternalMapApp.CHOOSE, plan.externalMap)
        assertEquals(listOf("point-1", "point-2", "point-3"), plan.legs.map { it.destinationPointId })
        assertEquals(listOf(elsewhere) + points.dropLast(1).map { it.coordinate }, plan.legs.map { it.from })
        assertTrue(plan.legs.all { it.geometry.isEmpty() && it.steps.isEmpty() && it.distanceMeters == 0.0 && it.durationSeconds == 0.0 })
        assertTrue(plan.legs.all(plan::acceptsLegProvider))
    }

    @Test
    fun `a chosen start is a stop to reach first`() {
        val plan = plan(start = points.first().coordinate).forExternalMap()

        assertEquals(listOf("point-1", "point-2", "point-3"), plan.legs.map { it.destinationPointId })
    }

    @Test
    fun `a round trip ends where it started`() {
        val back = plan(endPolicy = EndPolicy.RETURN_TO_START).forExternalMap().legs.last()

        assertEquals(elsewhere, back.to)
        assertNull(back.destinationPointId)
    }

    @Test
    fun `new trips always offer a choice and both legacy markers remain readable`() {
        MapProvider.entries.forEach { provider ->
            assertEquals(ExternalMapApp.CHOOSE, plan().copy(mapProvider = provider).forExternalMap().externalMap)
        }
        listOf(ExternalMapApp.AMAP, ExternalMapApp.GOOGLE_MAPS).forEach { old ->
            val trip = plan().forExternalMap(old)
            val progress = NavigationProgress(trip.id, legIndex = 1, completedPointIds = setOf("point-1"))
            val stored = StoredTourV2.from(trip, progress)
            val json = kotlinx.serialization.json.Json
            val restored = json.decodeFromString(StoredTourV2.serializer(), json.encodeToString(StoredTourV2.serializer(), stored))
            assertEquals(old, restored.toUnresolvedPlan(trip.mapProvider).externalMap)
            assertEquals(progress, restored.toNavigationProgress())
        }
    }

    @Test
    fun `a stored trip comes back with its app, legs and place in them`() {
        val plan = plan(endPolicy = EndPolicy.RETURN_TO_START).forExternalMap()
        val progress = NavigationProgress(
            plan.id, legIndex = 1, completedPointIds = setOf("point-1"), state = NavigationState.NAVIGATING,
            isPaused = true, pausedAtEpochMillis = 5L,
        )

        val stored = StoredTourV2.from(plan, progress)

        assertEquals(progress, stored.toNavigationProgress())
        assertEquals(plan.copy(state = NavigationState.NAVIGATING), stored.toUnresolvedPlan(plan.mapProvider))
    }

    @Test
    fun `a trip whose route left out the visited stops puts them first again`() {
        val rerouted = plan().copy(orderedPoints = listOf(points[2], points[0]))
        val progress = NavigationProgress(rerouted.id, legIndex = 0, completedPointIds = setOf("point-2"))

        val external = rerouted.withVisitedStopsFirst(progress).forExternalMap()

        assertEquals(listOf("point-2", "point-3", "point-1"), external.orderedPoints.map { it.id })
        assertEquals(1, external.continueAfterVisitedStops(progress).legIndex)
        assertEquals(0, external.continueAfterVisitedStops(NavigationProgress(rerouted.id)).legIndex)
    }

    @Test
    fun `the visited stops come in the order they were visited in`() {
        val rerouted = plan().copy(orderedPoints = listOf(points[1]))
        val progress = NavigationProgress(rerouted.id, completedPointIds = linkedSetOf("point-3", "point-1"))

        assertEquals(listOf("point-3", "point-1", "point-2"), rerouted.withVisitedStopsFirst(progress).orderedPoints.map { it.id })
    }

    private fun plan(start: GeoPoint = elsewhere, endPolicy: EndPolicy = EndPolicy.OPEN) = TourPlan(
        id = "tour",
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = points,
        orderedPoints = points,
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = endPolicy,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
        initialStart = start,
        mapProvider = MapProvider.GOOGLE,
    )
}
