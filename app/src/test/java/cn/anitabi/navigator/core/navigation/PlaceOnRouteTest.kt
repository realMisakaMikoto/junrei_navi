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
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where on the route the user is taken to be, when it uses a street twice, its corners lie close together or somebody goes back. */
class PlaceOnRouteTest {
    private val services = listOf(MapProvider.GOOGLE, MapProvider.AMAP)

    @Test
    fun `stopping on the date line midway along a street does not ask for another route`() = services.forEach { service ->
        val guided = guidedAlong(service, emptyList(), GeoPoint(0.0, 179.999), GeoPoint(0.0, -179.999))
        val middle = GeoPoint(0.0, 180.0)
        guided.stand(middle, seconds = 15)
        val update = guided.seenAt(middle)

        assertFalse("$service", update.requestReroute)
        assertNull("$service", update.progress.offRouteSinceEpochMillis)
        assertEquals("$service", 111.2, update.remainingDistanceMeters, 0.1)
    }

    @Test
    fun `a walker well off the street at the date line still needs another route`() = services.forEach { service ->
        val guided = guidedAlong(service, emptyList(), GeoPoint(0.0, -179.999), GeoPoint(0.0, 179.999))
        val beside = GeoPoint(0.0006, -180.0)
        guided.stand(beside, seconds = 15)
        val update = guided.seenAt(beside)

        assertTrue("$service", update.requestReroute)
        assertEquals("$service", 66.7, requireNotNull(update.routePosition).offsetMeters, 0.1)
    }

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

    /** As from satellites that jump: off the route around the turn back, a little beside it, and in the street the route takes later. */
    @Test
    fun `positions that stray turn nobody back before the turn back`() = forEveryWayBack { service, way ->
        val strays = listOf(way.at(600) to 25, way.at(334, 200) to 25, way.at(380, -60) to 25, way.at(334, 45) to 2, way.at(111, -80) to 12)
        strays.forEach { (stray, seconds) ->
            val wrong = (190..302 step 4).filter { x ->
                val guided = way.guided(service)
                guided.moveTo(way.at(0), way.at(x))
                guided.stand(stray, seconds)
                val goingOn = guided.moveTo(way.at(x + 3), way.at(322))
                goingOn.guidance?.turn != TurnKind.U_TURN_RIGHT || requireNotNull(goingOn.guidance.distanceMeters) > 14
            }
            assertEquals("$service, $way: places before the turn back from which it was not told, seen ${with(Town) { stray.metres() }}", emptyList<Int>(), wrong)
        }
    }

    /**
     * The positions, or the street on the map, can be off by more than a street is wide all the time. Here to
     * the side away from the street the route takes later: on the other side they are taken to be in that one.
     */
    @Test
    fun `whoever is seen some way beside the street all the time is found on the way back as well`() = forEveryWayBack { service, way ->
        val guided = way.guided(service)
        guided.moveTo(way.at(0, 40), way.at(334, 40))

        val wrong = (300 downTo 125).filter { x -> abs(requireNotNull(guided.seen(way.at(x, 40)).routePosition).alongMeters - (668 - x)) > 5 }

        assertEquals("$service, $way: places on the way back that were not found there", emptyList<Int>(), wrong)
    }

    /** The last position before was the one at the station where the ride began, and that lies in any direction. */
    @Test
    fun `on the walk after a ride the way back is found, and not before the turn back`() {
        val way = listOf(Town.station, at(10_334, 0), at(10_111, 0), at(10_111, -334))
        listOf(Town.first, at(20_000, 0), at(10_000, -10_000), at(10_000, 10_000)).forEach { seenBefore ->
            val guided = GuidedInTown(Town.trip(Town.withTimes, way), Town.RIDE, startsAt = Town.DEPARTURE)
            guided.stand(seenBefore, seconds = 5)
            guided.waitUntil(Town.ARRIVAL + 1_000L)
            assertEquals("the timetable moves the trip on", Town.LAST_WALK, guided.engine.progress.legIndex)

            val goingUp = guided.move(Town.METERS_PER_SECOND_ON_FOOT, way[0], way[1]).map { requireNotNull(it.routePosition).alongMeters }
            val goingBack = guided.move(Town.METERS_PER_SECOND_ON_FOOT, way[1], at(10_125, 0)).drop(30).map { requireNotNull(it.routePosition).alongMeters }

            assertTrue("${with(Town) { seenBefore.metres() }}: on the way up $goingUp", goingUp.zipWithNext().all { (one, next) -> next in one..one + 3 })
            assertTrue("${with(Town) { seenBefore.metres() }}: on the way back $goingBack", goingBack.zipWithNext().all { (one, next) -> next in one..one + 3 })
            assertTrue("${with(Town) { seenBefore.metres() }}: on the way back $goingBack", goingBack.first() > 334)
        }
    }

    /** Under the ground no position comes, and the last one is still from the station where the ride began. */
    @Test
    fun `until a position comes after a ride all of the walk lies ahead`() {
        val guided = GuidedInTown(Town.trip(Town.withTimes, listOf(Town.station, at(10_334, 0), at(10_111, 0), at(10_111, -334))), Town.RIDE, startsAt = Town.DEPARTURE)
        guided.stand(at(20_000, 0), seconds = 5)

        listOf(guided.waitUntil(Town.ARRIVAL + 60_000L), guided.changeLaterPlaces()).forEach { waiting ->
            assertEquals("the timetable moves the trip on", Town.LAST_WALK, waiting.progress.legIndex)
            assertNull("nobody knows where on the walk the user is", waiting.routePosition)
            assertEquals(891.0, waiting.remainingDistanceMeters, 1.0)
        }
        assertEquals("the first position", 881.0, guided.seen(at(10_010, 0)).remainingDistanceMeters, 1.0)
    }

    /** While the app still knows the route, only the stored step tells where the user was. */
    @Test
    fun `a trip ended and continued on the way back goes on there`() = forEveryWayBack { service, way ->
        val wrong = (300 downTo 125).filter { x ->
            val guided = way.guided(service)
            guided.moveTo(way.at(0), way.at(334), way.backAt(x))
            guided.endAndContinue()
            val goingOn = guided.seenAt(way.backAt(x - 1))
            goingOn.guidance?.turn != TurnKind.RIGHT || abs(requireNotNull(goingOn.guidance.distanceMeters) - (x - 1 - 111)) > 8
        }
        assertEquals("$service, $way: places on the way back from which it did not go on", emptyList<Int>(), wrong)
    }

    /** Up a street, back down it and into a side street, seen in one direction of the compass, the two ways [apart] metres apart. */
    private inner class WayBack(private val goesEast: Boolean, private val apart: Int) {
        /** [along] metres up the street and [beside] metres to the side of it on which the way back is. */
        fun at(along: Int, beside: Int = 0): GeoPoint = if (goesEast) Town.at(-beside, along) else Town.at(along, beside)

        fun backAt(along: Int): GeoPoint = at(along, apart)

        fun guided(service: MapProvider): GuidedInTown =
            guidedAlong(service, listOf(TurnKind.U_TURN_RIGHT, TurnKind.RIGHT), at(0), at(334), at(111, apart), at(111, apart - 334))

        override fun toString(): String = "${if (goesEast) "east" else "north"}, $apart m apart"
    }

    /** One line for both ways leaves the choice between them to rounding, so one place or one direction alone proves nothing. */
    private fun forEveryWayBack(check: (MapProvider, WayBack) -> Unit) = services.forEach { service ->
        listOf(true, false).forEach { goesEast -> listOf(0, 3).forEach { apart -> check(service, WayBack(goesEast, apart)) } }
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
