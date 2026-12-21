package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TravelMode
import kotlin.math.hypot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ordering never reads the way back to a window's start, so leaving that column out changes no order. */
class MatrixFromStartTest {
    private val anime = Anime(1, "Test")

    // Synthetic places in a small grid, out of order on purpose; none is a real pilgrimage point.
    private val points = (0 until 12).map { index ->
        PilgrimagePoint(
            id = "p$index",
            name = "p$index",
            coordinate = GeoPoint(10.0 + (index * 7 % 12) * 0.001, 20.0 + (index * 5 % 12) * 0.001),
        )
    }

    @Test
    fun `every end policy gets the same order with column 0 left out`() = runBlocking {
        listOf(EndPolicy.OPEN, EndPolicy.RETURN_TO_START, EndPolicy.FIXED).forEach { endPolicy ->
            RouteObjective.entries.forEach { objective ->
                val request = RoadPlanRequest(
                    anime = anime,
                    selectedPoints = points,
                    start = GeoPoint(10.0055, 20.0045),
                    mode = TravelMode.WALK,
                    objective = objective,
                    endPolicy = endPolicy,
                    fixedEndPointId = "p5".takeIf { endPolicy == EndPolicy.FIXED },
                )
                val full = DistanceRoadProvider(leavesOutFirstColumn = false)
                val fromStart = DistanceRoadProvider(leavesOutFirstColumn = true)

                val expected = TourPlanner(full, NoTransit).planRoad(request).orderedPoints.map { it.id }
                val actual = TourPlanner(fromStart, NoTransit).planRoad(request).orderedPoints.map { it.id }

                assertEquals("$endPolicy $objective", expected, actual)
                // Twelve stops make a window of nine and one of three, each asked from its start.
                assertEquals(2, fromStart.fromStartRequests)
                assertEquals(0, fromStart.fullRequests)
            }
        }
    }

    @Test
    fun `a provider that does not know the difference is asked for its full matrix`() = runBlocking {
        val full = DistanceRoadProvider(leavesOutFirstColumn = false)
        TourPlanner(full, NoTransit).planRoad(
            RoadPlanRequest(
                anime = anime,
                selectedPoints = points.take(4),
                start = GeoPoint(10.0, 20.0),
                mode = TravelMode.DRIVE,
                objective = RouteObjective.FASTEST,
                endPolicy = EndPolicy.OPEN,
            ),
        )
        assertEquals(1, full.fullRequests)
    }

    private class DistanceRoadProvider(private val leavesOutFirstColumn: Boolean) : ProviderAwareRoadRoutingProvider {
        var fullRequests = 0
        var fromStartRequests = 0

        override suspend fun matrix(
            mode: TravelMode,
            points: List<GeoPoint>,
            objective: RouteObjective,
            context: RoutingProviderContext,
        ): TravelMatrix {
            fullRequests += 1
            return matrixOf(points, leaveOutFirstColumn = false)
        }

        override suspend fun matrixFromStart(
            mode: TravelMode,
            points: List<GeoPoint>,
            objective: RouteObjective,
            context: RoutingProviderContext,
        ): TravelMatrix {
            if (!leavesOutFirstColumn) return super.matrixFromStart(mode, points, objective, context)
            fromStartRequests += 1
            return matrixOf(points, leaveOutFirstColumn = true)
        }

        override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix =
            matrix(mode, points, objective, RoutingProviderContext.GOOGLE)

        override suspend fun directions(
            mode: TravelMode,
            points: List<GeoPoint>,
            context: RoutingProviderContext,
        ): RoadRoute = RoadRoute(
            points.zipWithNext().map { (from, to) ->
                RoadRouteSegment(listOf(from, to), emptyList(), cost(from, to), cost(from, to))
            },
        )

        override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute =
            directions(mode, points, RoutingProviderContext.GOOGLE)

        /** As the app builds it from the server's elements: unknown is null, the diagonal is 0. */
        private fun matrixOf(points: List<GeoPoint>, leaveOutFirstColumn: Boolean): TravelMatrix {
            val values = points.mapIndexed { from, origin ->
                points.mapIndexed { to, destination ->
                    when {
                        from == to -> 0.0
                        leaveOutFirstColumn && to == 0 -> null
                        else -> cost(origin, destination)
                    }
                }
            }
            return TravelMatrix(durations = values, distances = values.map { row -> row.map { it?.times(1.3) } })
        }

        // Not symmetric, as real streets are not.
        private fun cost(from: GeoPoint, to: GeoPoint): Double =
            hypot(to.latitude - from.latitude, to.longitude - from.longitude) * 100_000 +
                if (to.latitude > from.latitude) 7.0 else 0.0
    }

    private object NoTransit : TransitJourneyProvider {
        override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney =
            error("Transit is not planned here")
    }
}
