package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.StoredTourV2
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiHttpClient
import java.time.OffsetDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The user's own order holds for the whole trip, also when the rest is planned again on the way. */
class OrderByHandTest {
    private val points = listOf("near", "middle", "far").mapIndexed { index, id ->
        PilgrimagePoint(id, id, GeoPoint(35.0 + (index + 1) * 0.01, 139.0))
    }
    private val byHand = listOf("far", "near", "middle")
    private val start = GeoPoint(35.0, 139.0)
    private var matrixCalls = 0
    private val planner = TourPlanner(
        roadProvider = object : RoadRoutingProvider {
            override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix {
                matrixCalls += 1
                val meters = points.map { from -> points.map { to -> TourOptimizer.haversineMeters(from, to) } }
                return TravelMatrix(meters, meters)
            }

            override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute =
                RoadRoute(points.zipWithNext().map { (from, to) -> RoadRouteSegment(listOf(from, to), emptyList(), 10.0, 10.0) })
        },
        transitProvider = object : TransitJourneyProvider {
            override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney = TransitJourney(
                listOf(TourLeg(from, to, TravelMode.TRANSIT, listOf(from, to), emptyList(), 10.0, 60.0, "TEST_ONLY")),
                query.departureTime!!,
                OffsetDateTime.parse(query.departureTime).plusMinutes(1).toString(),
            )
        },
    )

    @Test
    fun `a road trip keeps the user's order on the way, and one the app sorted is sorted for the new position`() = runTest {
        val own = planner.planRoad(roadRequest(byHand))
        val sorted = planner.planRoad(roadRequest(null))
        assertTrue(own.isOrderByHand)
        assertFalse(sorted.isOrderByHand)
        assertEquals(listOf("near", "middle", "far"), sorted.ids())
        matrixCalls = 0

        // Off the route, right next to the last place of the list.
        assertEquals(byHand, own.replannedFrom(points[1].coordinate).ids())
        assertEquals(listOf("far", "middle"), own.replannedFrom(points[1].coordinate, reached = setOf("near")).ids())
        assertEquals("the user's order needs no travel times", 0, matrixCalls)
        assertEquals("far", sorted.replannedFrom(points[2].coordinate).ids().first())
    }

    @Test
    fun `a transit trip keeps the user's order on the way`() = runTest {
        val own = planner.planTransit(transitRequest(byHand))
        assertTrue(own.isOrderByHand)
        assertEquals(listOf("near", "middle"), own.replannedFrom(points[1].coordinate, reached = setOf("far")).ids())

        val sorted = planner.planTransit(transitRequest(null))
        assertFalse(sorted.isOrderByHand)
        assertEquals("far", sorted.replannedFrom(points[2].coordinate).ids().first())
    }

    @Test
    fun `a trip for a map app and a saved trip remember whose order it is`() = runTest {
        assertTrue(planner.planForExternalMap(roadRequest(byHand)).isOrderByHand)
        assertTrue(planner.planForExternalMap(transitRequest(byHand)).isOrderByHand)
        assertFalse(planner.planForExternalMap(roadRequest(null)).isOrderByHand)

        val stored = StoredTourV2.from(planner.planRoad(roadRequest(byHand)), null)
        val written = json.encodeToString(StoredTourV2.serializer(), stored)
        val read = json.decodeFromString(StoredTourV2.serializer(), written)
        assertEquals(stored, read)
        assertTrue(read.toUnresolvedPlan().isOrderByHand)
        assertEquals(byHand, planner.rebuild(read.toUnresolvedPlan(), read.toUnresolvedPlan().orderedPoints).ids())
        assertTrue(planner.rebuild(read.toUnresolvedPlan(), read.toUnresolvedPlan().orderedPoints).isOrderByHand)
    }

    @Test
    fun `a trip saved before this was known still loads`() = runTest {
        val stored = StoredTourV2.from(planner.planRoad(roadRequest(byHand)), null)
        val older = json.encodeToString(StoredTourV2.serializer(), stored).replace(Regex(",\"isOrderByHand\":(true|false)"), "")
        assertFalse(older.contains("isOrderByHand"))

        val read = json.decodeFromString(StoredTourV2.serializer(), older)

        assertEquals(stored.copy(isOrderByHand = false), read)
        assertEquals(byHand, read.toUnresolvedPlan().ids())
    }

    private suspend fun TourPlan.replannedFrom(position: GeoPoint, reached: Set<String> = emptySet()): TourPlan =
        planner.replanRemaining(this, position, reached, NOW)

    private fun TourPlan.ids(): List<String> = orderedPoints.map(PilgrimagePoint::id)

    private fun roadRequest(order: List<String>?) = RoadPlanRequest(
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = points,
        start = start,
        mode = TravelMode.WALK,
        objective = RouteObjective.SHORTEST,
        endPolicy = EndPolicy.OPEN,
        manualOrderPointIds = order,
    )

    private fun transitRequest(order: List<String>?) = TransitPlanRequest(
        anime = Anime(1, "TEST_ONLY"),
        selectedPoints = points,
        start = start,
        endPolicy = EndPolicy.OPEN,
        timeMode = TransitTimeMode.NOW,
        anchorTime = NOW,
        manualOrderPointIds = order,
    )

    private companion object {
        const val NOW = "2026-12-22T09:00:00Z"
        val json = ApiHttpClient.defaultJson
    }
}
