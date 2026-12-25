package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Town.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where on the route the user is taken to be, when it uses a street twice, its corners lie close together or somebody goes back. */
class PlaceOnRouteTest {
    private val services = listOf(MapProvider.GOOGLE, MapProvider.AMAP)

    /** The street up to the turn back and the way back down it are one and the same line. */
    @Test
    fun `where the route turns back on its street the next turn comes nearer on the way back`() = services.forEach { service ->
        val guided = guidedAlong(service, listOf(TurnKind.U_TURN_RIGHT, TurnKind.RIGHT), at(0, 0), at(334, 0), at(111, 0), at(111, -334))

        val goingUp = guided.moveTo(at(0, 0), at(245, 0))
        assertEquals("$service", TurnKind.U_TURN_RIGHT, goingUp.guidance?.turn)
        assertEquals("$service", 0f, requireNotNull(goingUp.routePosition).bearingDegrees, 0.1f)

        val onTheWayBack = guided.moveTo(at(245, 0), at(334, 0), at(245, 0))
        assertEquals("$service", TurnKind.RIGHT, onTheWayBack.guidance?.turn)
        assertEquals("$service", 134.0, requireNotNull(onTheWayBack.guidance?.distanceMeters), 1.5)
        assertEquals("$service: the map turns with the way", 180f, requireNotNull(onTheWayBack.routePosition).bearingDegrees, 0.1f)
        assertTrue("$service: less is left than on the way up", onTheWayBack.remainingDistanceMeters < goingUp.remainingDistanceMeters)
        assertEquals("$service", 22.0, requireNotNull(guided.moveTo(at(245, 0), at(133, 0)).guidance?.distanceMeters), 1.5)
        assertEquals("$service", TurnKind.ARRIVE, guided.moveTo(at(133, 0), at(111, 0)).guidance?.turn)
    }

    /** Many cross the street before the place where the line turns, or the positions fall short of it. */
    @Test
    fun `whoever turns back a little before the turn that is drawn is on the way back as well`() = services.forEach { service ->
        val guided = guidedAlong(service, listOf(TurnKind.U_TURN_RIGHT, TurnKind.RIGHT), at(0, 0), at(120, 0), at(20, 0), at(20, -200))

        val onTheWayBack = guided.moveTo(at(0, 0), at(100, 0), at(60, 0))

        assertEquals("$service", TurnKind.RIGHT, onTheWayBack.guidance?.turn)
        assertEquals("$service", 40.0, requireNotNull(onTheWayBack.guidance?.distanceMeters), 1.5)
    }

    @Test
    fun `whoever goes back long before a turn back is found where they are`() = services.forEach { service ->
        val guided = guidedAlong(service, listOf(TurnKind.U_TURN_RIGHT, TurnKind.RIGHT), at(0, 0), at(334, 0), at(111, 0), at(111, -334))

        val wentBack = guided.moveTo(at(0, 0), at(290, 0), at(200, 0))

        assertEquals("$service", TurnKind.U_TURN_RIGHT, wentBack.guidance?.turn)
        assertEquals("$service", 200.0, requireNotNull(wentBack.routePosition).alongMeters, 1.0)
    }

    /** As out of a courtyard: at its beginning the route is nearer to its second corner than to the end of the first street. */
    @Test
    fun `the first turn is told also when the second one is close by`() = services.forEach { service ->
        val corners = arrayOf(at(0, 0), at(22, 0), at(22, 10), at(68, 10), at(68, 128))
        val guided = guidedAlong(service, listOf(TurnKind.RIGHT, TurnKind.LEFT, TurnKind.SHARP_RIGHT), *corners)

        val setOut = guided.seenAt(corners.first())

        assertEquals("$service", TurnKind.RIGHT, setOut.guidance?.turn)
        assertEquals("$service", 22.0, requireNotNull(setOut.guidance?.distanceMeters), 0.5)
        val told = guided.move(Town.METERS_PER_SECOND_ON_FOOT, *corners).mapNotNull { it.guidance?.turn }.distinct()
        assertEquals("$service", listOf(TurnKind.RIGHT, TurnKind.LEFT, TurnKind.SHARP_RIGHT, TurnKind.ARRIVE), told)
    }

    /** Round the block and on along the first street, as to a place on the side a car comes to only from there. */
    @Test
    fun `whoever goes back behind a turn is not taken to be where the route comes by there again`() = services.forEach { service ->
        val turns = listOf(TurnKind.LEFT, TurnKind.SHARP_LEFT, TurnKind.SLIGHT_LEFT, TurnKind.KEEP_LEFT)
        val corners = arrayOf(at(0, 0), at(0, 200), at(150, 200), at(150, 0), at(0, 0), at(0, 400))
        val guided = guidedAlong(service, turns, *corners)

        guided.moveTo(at(0, 0), at(0, 200), at(5, 200))
        val wentBack = guided.moveTo(at(5, 200), at(0, 200), at(0, 145))
        assertEquals("$service", 145.0, requireNotNull(wentBack.routePosition).alongMeters, 1.0)
        assertEquals("$service", TurnKind.SHARP_LEFT, wentBack.guidance?.turn)

        guided.stand(at(0, 145), seconds = 20)
        val told = guided.move(Town.METERS_PER_SECOND_ON_FOOT, at(0, 145), *corners.drop(1).toTypedArray()).mapNotNull { it.guidance?.turn }.distinct()
        assertEquals("$service", turns.drop(1) + TurnKind.ARRIVE, told)
    }

    @Test
    fun `on the way back the user stays there while the later places are changed`() = services.forEach { service ->
        val guided = guidedAlong(service, listOf(TurnKind.U_TURN_RIGHT, TurnKind.RIGHT), at(0, 0), at(334, 0), at(111, 0), at(111, -334))
        guided.moveTo(at(0, 0), at(334, 0), at(245, 0))

        guided.changeLaterPlaces()
        val goesOn = guided.seenAt(at(244, 0))

        assertEquals("$service", TurnKind.RIGHT, goesOn.guidance?.turn)
        assertEquals("$service", 133.0, requireNotNull(goesOn.guidance?.distanceMeters), 1.5)
    }

    /** As between two rides: no turn that is told says which of the two passages it is. */
    @Test
    fun `on a way without turns the user stays on the way back while the later places are changed`() = services.forEach { service ->
        val guided = guidedAlong(service, emptyList(), at(0, 0), at(334, 0), at(111, 0), at(111, -334))
        guided.moveTo(at(0, 0), at(334, 0), at(245, 0))

        guided.changeLaterPlaces()

        assertEquals("$service", 424.0, requireNotNull(guided.seenAt(at(244, 0)).routePosition).alongMeters, 1.5)
    }

    private fun GuidedInTown.moveTo(vararg way: GeoPoint): NavigationUpdate = move(Town.METERS_PER_SECOND_ON_FOOT, *way).last()

    /** A walk to one place along [corners], with a turn at each of them but the first and the last, or none at all. */
    private fun guidedAlong(service: MapProvider, turns: List<TurnKind>, vararg corners: GeoPoint): GuidedInTown {
        // Google names a step by the turn at its start, AMap by the one at its end.
        val kinds = if (service == MapProvider.GOOGLE) listOf(null) + turns else turns + null
        val steps = kinds.mapIndexed { index, kind ->
            val end = if (turns.isEmpty()) corners.lastIndex else index + 1
            val meters = RouteLine(corners.slice(index..end)).lengthMeters
            RouteStep("step $index", meters, meters, corners[index], kind)
        }
        val place = PilgrimagePoint("a", "a", corners.last())
        val leg = TourLeg(
            from = corners.first(), to = corners.last(), mode = TravelMode.WALK, geometry = corners.toList(), steps = steps,
            distanceMeters = steps.sumOf { it.distanceMeters }, durationSeconds = 300.0, source = "TEST_ONLY", provider = service,
            destinationPointId = place.id,
        )
        val trip = TourPlan(
            id = "tour", anime = Anime(1, "TEST_ONLY"), selectedPoints = listOf(place), orderedPoints = listOf(place), legs = listOf(leg),
            mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN, estimatedDurationSeconds = 300.0,
            attribution = listOf("TEST_ONLY"), dwellMinutes = 15,
        )
        return GuidedInTown(trip, legIndex = 0)
    }
}
