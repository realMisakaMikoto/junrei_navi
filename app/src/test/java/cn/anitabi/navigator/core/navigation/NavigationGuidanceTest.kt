package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the turn banner and the "next stop" button stand on. Near the equator, 0.001 degrees are 111 m. */
class NavigationGuidanceTest {
    private val start = GeoPoint(0.0, 0.0)
    private val turn = GeoPoint(0.002, 0.0)
    private val secondTurn = GeoPoint(0.002, 0.002)
    private val first = point("a", GeoPoint(0.004, 0.002))
    private val second = point("b", GeoPoint(0.006, 0.002))

    @Test
    fun `Google's arrow is the one of the next step, and the one after it follows`() {
        val engine = engineFor(MapProvider.GOOGLE, TurnKind.STRAIGHT, TurnKind.RIGHT, TurnKind.LEFT)

        val before = requireNotNull(engine.onLocation(GeoPoint(0.001, 0.0), 0L).guidance)
        assertEquals(TurnKind.RIGHT, before.turn)
        assertEquals(111.2, requireNotNull(before.distanceMeters), 0.5)
        assertEquals(TurnKind.LEFT, before.then)

        val between = requireNotNull(engine.onLocation(GeoPoint(0.002, 0.001), 1L).also { engine.onLocation(turn, 2L) }.guidance)
        assertEquals(TurnKind.RIGHT, between.turn)
        val afterTurn = requireNotNull(engine.onLocation(GeoPoint(0.002, 0.001), 3L).guidance)
        assertEquals(TurnKind.LEFT, afterTurn.turn)
        assertEquals("after the last turn comes the place", TurnKind.ARRIVE, afterTurn.then)

        engine.onLocation(secondTurn, 4L)
        val last = requireNotNull(engine.onLocation(GeoPoint(0.003, 0.002), 5L).guidance)
        assertEquals(TurnKind.ARRIVE, last.turn)
        assertEquals("to the place itself", 111.2, requireNotNull(last.distanceMeters), 0.5)
        assertNull(last.then)
        assertEquals("the last turn is behind, so no distance is spoken for it", "step 2", last.spoken())
    }

    @Test
    fun `AMap's arrow is the one of the step under way`() {
        val engine = engineFor(MapProvider.AMAP, TurnKind.RIGHT, TurnKind.LEFT, null)

        val before = requireNotNull(engine.onLocation(GeoPoint(0.001, 0.0), 0L).guidance)
        assertEquals(TurnKind.RIGHT, before.turn)
        assertEquals(TurnKind.LEFT, before.then)
        assertEquals("what is left of the way is shorter than the words say", "110 米后，右转", before.spoken())

        engine.onLocation(turn, 1L)
        val afterTurn = requireNotNull(engine.onLocation(GeoPoint(0.002, 0.001), 2L).guidance)
        assertEquals(TurnKind.LEFT, afterTurn.turn)
        assertEquals(TurnKind.ARRIVE, afterTurn.then)

        engine.onLocation(secondTurn, 3L)
        assertEquals(TurnKind.ARRIVE, requireNotNull(engine.onLocation(GeoPoint(0.003, 0.002), 4L).guidance).turn)
    }

    @Test
    fun `Baidu's arrow and words belong to the step under way, explicitly not Google's next step`() {
        val legacy = plan(MapProvider.BAIDU, listOf(TurnKind.RIGHT, TurnKind.LEFT, null))
        val words = listOf("右转进入人民路", "左转进入公园路", "到达目的地")
        val steps = legacy.legs.first().steps.mapIndexed { index, step -> step.copy(instruction = words[index]) }
        val trip = legacy.copy(legs = listOf(legacy.legs.first().copy(steps = steps)) + legacy.legs.drop(1))
        val engine = NavigationEngine(trip, NavigationProgress("tour", state = NavigationState.NAVIGATING))

        val before = requireNotNull(engine.onLocation(GeoPoint(0.001, 0.0), 0L).guidance)
        assertEquals(TurnKind.RIGHT, before.turn)
        assertEquals(TurnKind.LEFT, before.then)
        assertEquals("右转进入人民路", before.instruction)
        assertEquals(111.2, requireNotNull(before.distanceMeters), 0.5)
        assertTrue(before.isInstructionAhead)
        assertEquals("110 米后，右转", before.spoken())

        val google = requireNotNull(engineFor(MapProvider.GOOGLE, TurnKind.RIGHT, TurnKind.LEFT, null).onLocation(start, 0L).guidance)
        assertEquals("the same steps read from the next turn only for Google", TurnKind.LEFT, google.turn)

        engine.onLocation(turn, 1L)
        val afterTurn = requireNotNull(engine.onLocation(GeoPoint(0.002, 0.001), 2L).guidance)
        assertEquals(TurnKind.LEFT, afterTurn.turn)
        assertEquals(TurnKind.ARRIVE, afterTurn.then)
        assertEquals("左转进入公园路", afterTurn.instruction)

        engine.onLocation(secondTurn, 3L)
        val last = requireNotNull(engine.onLocation(GeoPoint(0.003, 0.002), 4L).guidance)
        assertEquals(TurnKind.ARRIVE, last.turn)
        assertEquals("到达目的地", last.instruction)
        assertNull(last.then)
    }

    @Test
    fun `words that tell a whole way are not joined with the distance of its end`() {
        val way = "沿某路向北步行200米右转"
        fun spokenAt(turn: TurnKind?, meters: Double?) = Guidance(turn, way, meters, wayMeters = 200.0).spoken(arrival = "到达 神社")

        assertEquals("at its beginning", way, spokenAt(TurnKind.RIGHT, 190.0))
        assertEquals("50 米后，右转", spokenAt(TurnKind.RIGHT, 50.0))
        assertEquals("a turn right here needs no distance", "右转", spokenAt(TurnKind.RIGHT, 12.0))
        assertEquals("50 米后，到达 神社", spokenAt(TurnKind.ARRIVE, 50.0))
        assertEquals("of a turn without a name only the words tell", way, spokenAt(null, 50.0))
        assertEquals("nobody knows how far", way, spokenAt(TurnKind.RIGHT, null))
    }

    @Test
    fun `aloud a turn is told without what Google writes below it`() {
        fun spokenAt(meters: Double?) = Guidance(TurnKind.LEFT, "左转，进入合成路\n可能有道路限制", meters).spoken()

        assertEquals("120 米后，左转，进入合成路", spokenAt(120.0))
        assertEquals("左转，进入合成路", spokenAt(12.0))
        assertEquals("左转，进入合成路", spokenAt(null))
    }

    @Test
    fun `with the last turn it is told which side of the road the place is on`() {
        val lastTurn = Guidance(TurnKind.ARRIVE, "右转，进入合成路\r\n\n 目的地在左侧 ", distanceMeters = 60.0, isInstructionAhead = false)
        assertEquals("右转，进入合成路，目的地在左侧", lastTurn.spoken())
    }

    @Test
    fun `a turn is told until it is made, for every service`() {
        listOf(MapProvider.GOOGLE, MapProvider.AMAP, MapProvider.BAIDU).forEach { provider ->
            // Google names a step by the turn at its start, AMap and Baidu by the one at its end.
            val turns = if (provider == MapProvider.GOOGLE) arrayOf(null, TurnKind.RIGHT, TurnKind.LEFT) else arrayOf(TurnKind.RIGHT, TurnKind.LEFT, null)
            val engine = engineFor(provider, *turns)

            val justBefore = engine.onLocation(GeoPoint(0.0018, 0.0), 0L) // 22 m before the turn
            assertEquals("$provider", 1, justBefore.progress.stepIndex)
            assertEquals("$provider", TurnKind.RIGHT, justBefore.guidance?.turn)
            assertEquals("$provider", 22.2, requireNotNull(justBefore.guidance?.distanceMeters), 0.5)

            val made = engine.onLocation(GeoPoint(0.00195, 0.0), 1_000L) // 5 m before it
            assertEquals("$provider", TurnKind.LEFT, made.guidance?.turn)
            val wavering = engine.onLocation(GeoPoint(0.0018, 0.0), 2_000L)
            assertEquals("$provider does not go back to it", TurnKind.LEFT, wavering.guidance?.turn)
        }
    }

    /** Later stops are often edited while waiting at a corner; the way to the next place stays as it is. */
    @Test
    fun `a trip changed just before a turn still tells that turn`() {
        listOf(MapProvider.GOOGLE, MapProvider.AMAP).forEach { provider ->
            val turns = if (provider == MapProvider.GOOGLE) arrayOf(null, TurnKind.RIGHT, TurnKind.LEFT) else arrayOf(TurnKind.RIGHT, TurnKind.LEFT, null)
            fun changedAt(position: GeoPoint, seconds: Int): NavigationEngine {
                val before = engineFor(provider, *turns)
                repeat(seconds) { before.onLocation(position, it * 1_000L) }
                assertEquals("$provider", 1, before.progress.stepIndex)
                return NavigationEngine(plan(provider, turns.toList()), before.progress).also { it.onTick(seconds * 1_000L) }
            }

            val ahead = changedAt(GeoPoint(0.0018, 0.0), seconds = 1).onLocation(GeoPoint(0.0018, 0.0), 2_000L).guidance
            assertEquals("$provider", TurnKind.RIGHT, ahead?.turn)
            assertEquals("$provider", 22.2, requireNotNull(ahead?.distanceMeters), 0.5)

            val behind = changedAt(GeoPoint(0.002, 0.001), seconds = 7).onLocation(GeoPoint(0.002, 0.001), 8_000L).guidance
            assertEquals("$provider", TurnKind.LEFT, behind?.turn)
        }
    }

    /** Positions stray by some metres, and right behind a corner that can be to the wrong side of it. */
    @Test
    fun `a turn made before the trip was changed is not told again after it`() {
        listOf(MapProvider.GOOGLE, MapProvider.AMAP).forEach { provider ->
            val turns = if (provider == MapProvider.GOOGLE) listOf(null, TurnKind.RIGHT, TurnKind.LEFT) else listOf(TurnKind.RIGHT, TurnKind.LEFT, null)
            fun toldAfter(before: NavigationEngine): TurnKind? {
                val changed = NavigationEngine(plan(provider, turns, next = point("c", GeoPoint(0.006, 0.004))), before.progress)
                changed.takeOverFrom(before)
                changed.onTick(2_000L)
                return changed.onLocation(GeoPoint(0.00188, 0.0), 3_000L).guidance?.turn
            }

            val behindTheCorner = engineFor(provider, *turns.toTypedArray()).also { it.onLocation(GeoPoint(0.002, 0.00007), 1_000L) }
            assertEquals("$provider", 1, behindTheCorner.progress.stepIndex)
            assertEquals("$provider", TurnKind.LEFT, toldAfter(behindTheCorner))
            val wavering = engineFor(provider, *turns.toTypedArray()).also {
                it.onLocation(GeoPoint(0.002, 0.00007), 1_000L)
                it.onLocation(GeoPoint(0.00188, 0.0), 1_500L)
            }
            assertEquals("$provider, seen before the corner again", TurnKind.LEFT, toldAfter(wavering))
            val stillBefore = engineFor(provider, *turns.toTypedArray()).also { it.onLocation(GeoPoint(0.0018, 0.0), 1_000L) }
            assertEquals("$provider", TurnKind.RIGHT, toldAfter(stillBefore))
            val otherTurns = engineFor(provider, null, TurnKind.STRAIGHT, null).also { it.onLocation(GeoPoint(0.002, 0.00007), 1_000L) }
            assertEquals("$provider: that was another way", TurnKind.RIGHT, toldAfter(otherTurns))
        }
    }

    /** The street up to the turn back and the way back down it are one and the same line. */
    @Test
    fun `where the route turns back on its street the next turn comes nearer on the way back`() {
        val back = GeoPoint(0.003, 0.0)
        val corner = GeoPoint(0.001, 0.0)
        val place = GeoPoint(0.001, -0.003)
        listOf(MapProvider.GOOGLE, MapProvider.AMAP).forEach { provider ->
            val kinds = if (provider == MapProvider.GOOGLE) listOf(null, TurnKind.U_TURN_RIGHT, TurnKind.RIGHT) else listOf(TurnKind.U_TURN_RIGHT, TurnKind.RIGHT, null)
            val steps = kinds.zip(listOf(start to 334.0, back to 222.0, corner to 334.0))
                .mapIndexed { index, (kind, from) -> RouteStep("step $index", from.second, 100.0, from.first, kind) }
            val whole = plan(provider, listOf(null, null, null))
            val upAndDown = leg(listOf(start, back, corner, place), steps, provider, "a", 890.0)
            val trip = whole.copy(legs = listOf(upAndDown) + whole.legs.drop(1), orderedPoints = listOf(point("a", place), second))
            val engine = NavigationEngine(trip, NavigationProgress("tour", state = NavigationState.NAVIGATING))
            var now = 0L
            fun walkTo(from: Double, to: Double): NavigationUpdate {
                val way = generateSequence(from) { it + 0.00001 * (if (to > from) 1 else -1) }.takeWhile { if (to > from) it <= to else it >= to }
                return way.map { engine.onLocation(GeoPoint(it, 0.0), now.also { now += 1_000L }) }.last()
            }

            val goingUp = walkTo(0.0, 0.0022)
            assertEquals("$provider", TurnKind.U_TURN_RIGHT, goingUp.guidance?.turn)
            assertEquals("$provider", 0f, requireNotNull(goingUp.routePosition).bearingDegrees, 0.1f)
            walkTo(0.0022, 0.003)

            val onTheWayBack = walkTo(0.003, 0.0022)
            assertEquals("$provider", TurnKind.RIGHT, onTheWayBack.guidance?.turn)
            assertEquals("$provider", 133.4, requireNotNull(onTheWayBack.guidance?.distanceMeters), 1.5)
            assertEquals("$provider: the map turns with the way", 180f, requireNotNull(onTheWayBack.routePosition).bearingDegrees, 0.1f)
            assertTrue("$provider: less is left than on the way up", onTheWayBack.remainingDistanceMeters < goingUp.remainingDistanceMeters)
            val byTheCorner = walkTo(0.0022, 0.0012)
            assertEquals("$provider", 22.2, requireNotNull(byTheCorner.guidance?.distanceMeters), 1.5)
            assertEquals("$provider", TurnKind.ARRIVE, walkTo(0.0012, 0.001).guidance?.turn)
        }
    }

    /** The turn counts as begun 30 m before it, and behind a bend that is less as the crow flies. */
    @Test
    fun `a turn behind a bend is not lost when the position strays back a little before it`() {
        val bend = GeoPoint(0.002, 0.0)
        val corner = GeoPoint(0.002, 0.00016)
        val place = GeoPoint(0.004, 0.00016)
        val steps = listOf(RouteStep("step 0", 240.0, 180.0, start, null), RouteStep("step 1", 222.0, 170.0, corner, TurnKind.LEFT))
        val whole = plan(MapProvider.GOOGLE, listOf(null, null, null))
        val leg = leg(listOf(start, bend, corner, place), steps, MapProvider.GOOGLE, "a", 462.0)
        val trip = whole.copy(legs = listOf(leg) + whole.legs.drop(1), orderedPoints = listOf(point("a", place), second))
        val engine = NavigationEngine(trip, NavigationProgress("tour", state = NavigationState.NAVIGATING))

        val near = engine.onLocation(GeoPoint(0.0019, 0.0), 0L)
        assertEquals("begun, and still told", 1 to TurnKind.LEFT, near.progress.stepIndex to near.guidance?.turn)
        val strayed = engine.onLocation(GeoPoint(0.00186, 0.0), 1_000L)
        assertEquals(TurnKind.LEFT, strayed.guidance?.turn)
        assertEquals(33.4, requireNotNull(strayed.guidance?.distanceMeters), 0.5)
    }

    @Test
    fun `whoever walks on while the later places are changed has left the place all the same`() {
        val before = stayingAtFirst()
        val onTheWayToTheNext = GeoPoint(0.005, 0.002) // 111 m from the place
        before.onLocation(onTheWayToTheNext, 10_000L)
        val changed = NavigationEngine(plan(MapProvider.GOOGLE, listOf(null, null, null), next = point("c", GeoPoint(0.006, 0.004))), before.progress)
        changed.takeOverFrom(before)

        (11_000L..21_000L step 1_000L).forEach { now -> changed.onLocation(onTheWayToTheNext, now) }

        assertEquals(NavigationState.NEXT_STOP, changed.progress.state)
    }

    @Test
    fun `without a position the last step is not told as a turn being made`() {
        val onLastStep = NavigationProgress("tour", state = NavigationState.NAVIGATING, stepIndex = 2)
        val engine = NavigationEngine(plan(MapProvider.GOOGLE, listOf(null, null, TurnKind.LEFT)), onLastStep)

        assertTrue(requireNotNull(engine.onTick(0L).guidance).isInstructionAhead)
        val behindTheTurn = requireNotNull(engine.onLocation(GeoPoint(0.003, 0.002), 1_000L).guidance)
        assertFalse(behindTheTurn.isInstructionAhead)
    }

    @Test
    fun `a turn no position came near is left behind once the user keeps going after it`() {
        listOf(MapProvider.GOOGLE, MapProvider.AMAP).forEach { provider ->
            val turns = if (provider == MapProvider.GOOGLE) arrayOf(null, TurnKind.RIGHT, TurnKind.LEFT) else arrayOf(TurnKind.RIGHT, TurnKind.LEFT, null)
            val engine = engineFor(provider, *turns)
            engine.onLocation(GeoPoint(0.001, 0.0), 0L)

            // The satellites come back three minutes later and 111 m after the turn, on the street it leads into.
            val back = engine.onLocation(GeoPoint(0.002, 0.001), 180_000L)
            assertEquals("$provider: one position proves nothing yet", 0, back.progress.stepIndex)
            val going = (181_000L..185_000L step 1_000L).map { now -> engine.onLocation(GeoPoint(0.002, 0.0011), now) }.last()
            assertEquals("$provider", 1, going.progress.stepIndex)
            assertEquals("$provider", TurnKind.LEFT, going.guidance?.turn)
            assertEquals("$provider", 100.0, requireNotNull(going.guidance?.distanceMeters), 1.0)
        }
    }

    @Test
    fun `a turn is left behind too when the positions stay some way beside the route`() {
        val engine = engineFor(MapProvider.GOOGLE, null, TurnKind.RIGHT, TurnKind.LEFT)
        engine.onLocation(GeoPoint(0.001, 0.0), 0L)

        // 45 m beside the street after the turn: too far to be on it, too near for another route.
        val beside = GeoPoint(0.0016, 0.001)
        val early = (20_000L..34_000L step 1_000L).map { now -> engine.onLocation(beside, now) }
        assertEquals("that far away it can still be the satellites", setOf(0), early.map { it.progress.stepIndex }.toSet())
        assertEquals("no other route is asked for", false, early.any { it.requestReroute })

        val sure = engine.onLocation(beside, 35_000L)
        assertEquals(1, sure.progress.stepIndex)
        assertEquals(TurnKind.LEFT, sure.guidance?.turn)
    }

    @Test
    fun `a stray position further along does not skip the turn ahead`() {
        val engine = engineFor(MapProvider.GOOGLE, null, TurnKind.RIGHT, TurnKind.LEFT)
        engine.onLocation(GeoPoint(0.001, 0.0), 0L)
        engine.onLocation(GeoPoint(0.002, 0.001), 1_000L)
        engine.onLocation(GeoPoint(0.0011, 0.0), 2_000L)
        val later = engine.onLocation(GeoPoint(0.002, 0.001), 7_000L)
        assertEquals("the time starts again with each stray position", TurnKind.RIGHT, later.guidance?.turn)
        assertEquals(TurnKind.RIGHT, engine.onLocation(GeoPoint(0.0012, 0.0), 8_000L).guidance?.turn)
    }

    @Test
    fun `a turn missed on one leg does not skip a turn of the next`() {
        val plan = plan(MapProvider.GOOGLE, listOf(null, TurnKind.RIGHT, TurnKind.LEFT)).let { plan ->
            plan.copy(legs = listOf(plan.legs[0], plan.legs[0].copy(destinationPointId = "b")))
        }
        val engine = NavigationEngine(plan, NavigationProgress("tour", state = NavigationState.NAVIGATING))
        engine.onLocation(GeoPoint(0.002, 0.001), 1_000L)
        engine.manualArrival()
        engine.onTick(2_000L)
        engine.leaveStop()
        engine.onTick(3_000L)
        assertEquals(1, engine.progress.legIndex)

        assertEquals(0, engine.onLocation(GeoPoint(0.002, 0.001), 60_000L).progress.stepIndex)
    }

    @Test
    fun `near a turn the same words are not spoken again as a new step`() {
        val engine = engineFor(MapProvider.GOOGLE, null, TurnKind.RIGHT, TurnKind.LEFT)
        val near = engine.onLocation(GeoPoint(0.0016, 0.0), 0L) // 44 m before the turn
        val nearer = engine.onLocation(GeoPoint(0.0018, 0.0), 1_000L)
        assertEquals(near.announcementKey, nearer.announcementKey)
    }

    @Test
    fun `waiting at the lights before a turn does not have it announced again and again`() {
        val engine = engineFor(MapProvider.GOOGLE, null, TurnKind.RIGHT, TurnKind.LEFT)
        val far = engine.onLocation(GeoPoint(0.0013, 0.0), 0L) // 78 m before the turn
        val close = engine.onLocation(GeoPoint(0.0016, 0.0), 1_000L) // 44 m
        val wavering = listOf(0.0015, 0.0016, 0.0015).mapIndexed { index, latitude -> // 56 m, 44 m, 56 m
            engine.onLocation(GeoPoint(latitude, 0.0), 2_000L + index * 1_000L)
        }

        assertNotEquals("from close by it is told a second time", far.announcementKey, close.announcementKey)
        assertEquals(setOf(close.announcementKey), wavering.map { it.announcementKey }.toSet())
    }

    @Test
    fun `a turn already made is not spoken again just before the place`() {
        val engine = engineFor(MapProvider.GOOGLE, null, TurnKind.RIGHT, TurnKind.LEFT)
        engine.onLocation(turn, 0L)
        engine.onLocation(secondTurn, 1_000L)
        val onTheLastStreet = engine.onLocation(GeoPoint(0.003, 0.002), 2_000L)
        val nearThePlace = engine.onLocation(GeoPoint(0.0036, 0.002), 3_000L) // 44 m before it
        assertEquals(NavigationState.NAVIGATING, nearThePlace.progress.state)
        assertEquals(onTheLastStreet.announcementKey, nearThePlace.announcementKey)
    }

    @Test
    fun `a route that comes back past its start begins at its start`() {
        val outAndBack = listOf(start, GeoPoint(0.002, 0.0), GeoPoint(0.002, 0.0001), GeoPoint(-0.002, 0.0001))
        val plan = plan(MapProvider.GOOGLE, listOf(null, null, null)).let { plan ->
            plan.copy(legs = listOf(plan.legs[0].copy(geometry = outAndBack, to = outAndBack.last(), steps = emptyList()), plan.legs[1]))
        }
        val engine = NavigationEngine(plan, NavigationProgress("tour", state = NavigationState.NAVIGATING))
        // Closer to the way back than to the way out, as satellites have it.
        val position = requireNotNull(engine.onLocation(GeoPoint(0.0, 0.00009), 0L).routePosition)
        assertEquals(0.0, position.alongMeters, 1.0)
    }

    @Test
    fun `a turn the service did not name in a known way has no arrow but keeps its words`() {
        val guidance = requireNotNull(engineFor(MapProvider.AMAP, null, null, null).onLocation(start, 0L).guidance)
        assertNull(guidance.turn)
        assertNull(guidance.then)
        assertEquals("step 0", guidance.instruction)
    }

    @Test
    fun `what is left is counted along the route and not straight through the houses`() {
        val engine = engineFor(MapProvider.GOOGLE, null, null, null)

        val update = engine.onLocation(GeoPoint(0.001, 0.0), 0L)

        // 111 m to the turn, 222 m east, 222 m north, and the second leg of 222 m.
        assertEquals(111.2 + 222.4 + 222.4 + 222.0, update.remainingDistanceMeters, 1.5)
        val position = requireNotNull(update.routePosition)
        assertEquals(111.2, position.alongMeters, 0.5)
        assertEquals(0f, position.bearingDegrees, 0.1f)
    }

    @Test
    fun `before the first position the whole leg is left and the turn has no distance`() {
        val update = engineFor(MapProvider.GOOGLE, null, TurnKind.RIGHT, null).onTick(0L)
        assertNull(update.routePosition)
        assertEquals(555.0 + 222.0, update.remainingDistanceMeters, 0.1)
        assertNull(requireNotNull(update.guidance).distanceMeters)
        assertEquals("step 1", update.instruction)
    }

    @Test
    fun `a stay can be ended at any moment, by the way a full stay ends`() {
        val engine = stayingAtFirst()

        assertEquals(NavigationState.NEXT_STOP, engine.leaveStop().progress.state)
        assertNull(engine.progress.dwellingUntilEpochMillis)
        assertEquals(setOf("a"), engine.progress.completedPointIds)
        assertEquals(NavigationState.NAVIGATING, engine.onTick(3_000L).progress.state)
        assertEquals(1, engine.progress.legIndex)
        assertNotNull(engine.onLocation(GeoPoint(0.005, 0.002), 4_000L).routePosition)
    }

    @Test
    fun `leaving a place early has a transit trip planned again, as a full stay does`() {
        val engine = stayingAtFirst()
        val left = engine.leaveStop()
        val transit = plan(MapProvider.GOOGLE, listOf(null, null, null)).copy(mode = TravelMode.TRANSIT)
        assertTrue(TransitRefreshPolicy.shouldRefresh(transit, left.progress, left.targetPointId, 3_000L))
    }

    @Test
    fun `leaving the last place completes the tour`() {
        val engine = stayingAtFirst()
        engine.leaveStop()
        engine.onTick(3_000L)
        engine.onLocation(second.coordinate, 4_000L)
        engine.onTick(5_000L)

        assertEquals("at once, with no next place to head for", NavigationState.COMPLETED, engine.leaveStop().progress.state)
        assertEquals(setOf("a", "b"), engine.progress.completedPointIds)
        assertEquals(NavigationState.COMPLETED, engine.onTick(6_000L).progress.state)
    }

    @Test
    fun `there is nothing to leave while on the way`() {
        val engine = engineFor(MapProvider.GOOGLE, null, null, null)
        assertEquals(NavigationState.NAVIGATING, engine.leaveStop().progress.state)
    }

    @Test
    fun `walking on ends the stay after ten seconds away`() {
        val engine = stayingAtFirst()
        val onTheWayToTheNext = GeoPoint(0.005, 0.002) // 111 m from the place

        assertEquals(NavigationState.DWELLING, engine.onLocation(onTheWayToTheNext, 10_000L).progress.state)
        assertEquals(NavigationState.DWELLING, engine.onLocation(onTheWayToTheNext, 19_999L).progress.state)
        assertEquals(NavigationState.NEXT_STOP, engine.onLocation(onTheWayToTheNext, 20_000L).progress.state)
    }

    @Test
    fun `looking for the angle of a scene and a single stray fix do not end the stay`() {
        val engine = stayingAtFirst()
        val around = GeoPoint(0.0045, 0.002) // 56 m from the place
        val astray = GeoPoint(0.006, 0.004)

        (10_000L..60_000L step 1_000L).forEach { now -> engine.onLocation(around, now) }
        engine.onLocation(astray, 61_000L)
        (62_000L..80_000L step 1_000L).forEach { now -> engine.onLocation(around, now) }
        engine.onLocation(astray, 81_000L)

        assertEquals(NavigationState.DWELLING, engine.progress.state)
    }

    @Test
    fun `a rough position does not end the stay`() {
        val engine = stayingAtFirst()
        (10_000L..60_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.006, 0.004), now, accuracyMeters = 100.0) }
        assertEquals(NavigationState.DWELLING, engine.progress.state)
    }

    @Test
    fun `a place marked as reached from afar keeps its stay until the user moves on from there`() {
        val engine = engineFor(MapProvider.GOOGLE, null, null, null)
        val outsideTheFence = GeoPoint(0.002, 0.0015) // about 230 m from the place
        engine.onLocation(outsideTheFence, 0L)
        engine.manualArrival()
        engine.onTick(1_000L)

        (2_000L..60_000L step 1_000L).forEach { now -> engine.onLocation(outsideTheFence, now) }
        assertEquals(NavigationState.DWELLING, engine.progress.state)

        val movedOn = GeoPoint(0.002, 0.0)
        (61_000L..71_000L step 1_000L).forEach { now -> engine.onLocation(movedOn, now) }
        assertEquals(NavigationState.NEXT_STOP, engine.progress.state)
    }

    @Test
    fun `standing at a next place close by ends the stay too`() {
        val neighbour = point("b", GeoPoint(0.0045, 0.002)) // 56 m from the first place
        val engine = NavigationEngine(
            plan(MapProvider.GOOGLE, listOf(null, null, null), next = neighbour),
            NavigationProgress("tour", legIndex = 0, state = NavigationState.NAVIGATING),
        )
        engine.onLocation(first.coordinate, 0L)
        engine.onTick(1_000L)

        (2_000L..12_000L step 1_000L).forEach { now -> engine.onLocation(neighbour.coordinate, now) }
        engine.onTick(13_000L)

        assertEquals(1, engine.progress.legIndex)
        assertEquals(NavigationState.ARRIVING, engine.onLocation(neighbour.coordinate, 14_000L).progress.state)
    }

    @Test
    fun `a stay taken up again after a restart ends by walking once the user was seen at the place`() {
        val engine = NavigationEngine(
            plan(MapProvider.GOOGLE, listOf(null, null, null)),
            NavigationProgress("tour", state = NavigationState.DWELLING, completedPointIds = setOf("a"), dwellingUntilEpochMillis = 900_000L),
        )
        (0L..30_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.007 + now / 1e7, 0.002), now) }
        assertEquals("nothing says that they were there", NavigationState.DWELLING, engine.progress.state)
        engine.onLocation(first.coordinate, 31_000L)
        (32_000L..42_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.005, 0.002), now) }
        assertEquals(NavigationState.NEXT_STOP, engine.progress.state)
    }

    @Test
    fun `a stay goes on by walking away although the plan made after a restart has no leg to its place`() {
        val began = GeoPoint(0.02, 0.0)
        val home = point("home", began)
        // What is left was planned again from the place: only the way to b.
        val plan = plan(MapProvider.GOOGLE, listOf(null, null, null)).let { plan ->
            plan.copy(selectedPoints = listOf(home) + plan.selectedPoints, orderedPoints = listOf(second), legs = plan.legs.drop(1), initialStart = began)
        }
        val reopened = NavigationProgress(
            "tour", legIndex = 1, state = NavigationState.DWELLING,
            completedPointIds = setOf("a", "home"), dwellingUntilEpochMillis = 900_000L,
        ).afterRouteRefresh(hasRemainingLegs = true)
        val engine = NavigationEngine(plan, reopened)

        engine.onLocation(first.coordinate, 1_000L)
        (2_000L..12_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.005, 0.002), now) } // 111 m from it

        assertEquals(NavigationState.NEXT_STOP, engine.progress.state)
        assertEquals("b", engine.onTick(13_000L).targetPointId)
    }

    @Test
    fun `a stay taken up again without its leg waits like any other until the user was seen there`() {
        val plan = plan(MapProvider.GOOGLE, listOf(null, null, null)).let { it.copy(orderedPoints = listOf(second), legs = it.legs.drop(1)) }
        val engine = NavigationEngine(
            plan,
            NavigationProgress(
                "tour", legIndex = -1, state = NavigationState.DWELLING,
                completedPointIds = setOf("a"), dwellingUntilEpochMillis = 900_000L,
            ),
        )
        (0L..30_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.007 + now / 1e7, 0.002), now) }
        assertEquals(NavigationState.DWELLING, engine.progress.state)
    }

    @Test
    fun `a ride that runs late does not leave its place before it got there`() {
        val plan = plan(MapProvider.GOOGLE, listOf(null, null, null)).let { plan ->
            val ride = TransitLegDetails(vehicleMode = "BUS", arrivalTime = "1970-01-01T00:01:00Z")
            plan.copy(mode = TravelMode.TRANSIT, legs = listOf(plan.legs[0].copy(mode = TravelMode.TRANSIT, transit = ride, steps = emptyList()), plan.legs[1]))
        }
        val engine = NavigationEngine(plan, NavigationProgress("tour", state = NavigationState.NAVIGATING))
        engine.onLocation(start, 50_000L)
        engine.onTick(60_000L)
        engine.onTick(61_000L)
        assertEquals("the timetable says they are there", NavigationState.DWELLING, engine.progress.state)
        // The bus is still on its way, 11 m further every second.
        (62_000L..90_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint((now - 62_000L) / 1e7, 0.0), now) }
        assertEquals(NavigationState.DWELLING, engine.progress.state)

        engine.onLocation(first.coordinate, 200_000L)
        (201_000L..211_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.005, 0.002), now) }
        assertEquals("from there on the stay ends as any other", NavigationState.NEXT_STOP, engine.progress.state)
    }

    @Test
    fun `looking for a place to park does not end the stay, driving on does`() {
        val far = point("b", GeoPoint(0.05, 0.002))
        val plan = plan(MapProvider.GOOGLE, listOf(null, null, null), next = far).copy(mode = TravelMode.DRIVE)
        val engine = NavigationEngine(plan, NavigationProgress("tour", state = NavigationState.NAVIGATING))
        engine.onLocation(first.coordinate, 1_000L)
        engine.onTick(2_000L)
        (3_000L..120_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.0065, 0.002), now) } // 278 m on
        assertEquals(NavigationState.DWELLING, engine.progress.state)
        (121_000L..151_000L step 1_000L).forEach { now -> engine.onLocation(GeoPoint(0.009, 0.002), now) } // 556 m on
        assertEquals(NavigationState.NEXT_STOP, engine.progress.state)
    }

    @Test
    fun `a GPS jump never points four kilometres back with only fifty metres left`() {
        val corner = GeoPoint(0.0, 0.001)
        val goal = GeoPoint(0.0382, 0.001)
        val close = GeoPoint(0.03775, 0.001)
        val steps = listOf(
            RouteStep("向东", 111.0, 80.0, start, TurnKind.STRAIGHT),
            RouteStep("左转", 4250.0, 3000.0, corner, TurnKind.LEFT),
        )
        val trip = plan(MapProvider.GOOGLE, emptyList()).copy(
            legs = listOf(leg(listOf(start, corner, goal), steps, MapProvider.GOOGLE, "a", 4361.0)),
        )
        val engine = NavigationEngine(trip, NavigationProgress("tour", state = NavigationState.NAVIGATING))
        assertEquals(TurnKind.LEFT, engine.onLocation(start, 0).guidance?.turn)
        val jumped = engine.onLocation(close, 1000)
        assertEquals(50.0, jumped.remainingDistanceMeters, 1.0)
        assertNull(jumped.guidance)
        assertTrue(jumped.instruction.isEmpty())
        assertTrue(jumped.confirmingPosition)
        val message = cn.anitabi.navigator.navigation.navigationSentence(trip, jumped)
        assertNull(message.spoken)
        assertEquals("正在确认位置", message.shown)
        assertNull(engine.onTick(2000).guidance)
        // A bad fix must not advance the route irreversibly.
        assertEquals(TurnKind.LEFT, engine.onLocation(start, 3000).guidance?.turn)
        engine.onLocation(corner, 100_000)
        val next = engine.onLocation(GeoPoint(0.002, 0.001), 280_000)
        assertEquals(TurnKind.ARRIVE, next.guidance?.turn)
        assertTrue(requireNotNull(next.guidance?.distanceMeters) <= next.remainingDistanceMeters + 0.01)
    }

    private fun stayingAtFirst(): NavigationEngine = engineFor(MapProvider.GOOGLE, null, null, null).apply {
        onLocation(first.coordinate, 1_000L)
        onTick(2_000L)
        assertEquals(NavigationState.DWELLING, progress.state)
    }

    private fun engineFor(provider: MapProvider, vararg turns: TurnKind?) = NavigationEngine(
        plan(provider, turns.toList()),
        NavigationProgress("tour", state = NavigationState.NAVIGATING),
    )

    private fun plan(provider: MapProvider, turns: List<TurnKind?>, next: PilgrimagePoint = second): TourPlan {
        val steps = turns.zip(listOf(start, turn, secondTurn)).mapIndexed { index, (kind, at) -> RouteStep("step $index", 185.0, 130.0, at, kind) }
        val legs = listOf(
            leg(listOf(start, turn, secondTurn, first.coordinate), steps, provider, "a", 555.0),
            leg(listOf(first.coordinate, next.coordinate), emptyList(), provider, "b", 222.0),
        )
        return TourPlan(
            id = "tour", anime = Anime(1, "Test"), selectedPoints = listOf(first, next), orderedPoints = listOf(first, next),
            legs = legs, mode = TravelMode.WALK, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 600.0, attribution = emptyList(), dwellMinutes = 15,
        )
    }

    private fun leg(geometry: List<GeoPoint>, steps: List<RouteStep>, provider: MapProvider, destination: String, meters: Double) = TourLeg(
        from = geometry.first(), to = geometry.last(), mode = TravelMode.WALK, geometry = geometry, steps = steps,
        distanceMeters = meters, durationSeconds = 300.0, source = "test", provider = provider, destinationPointId = destination,
    )

    private fun point(id: String, coordinate: GeoPoint) = PilgrimagePoint(id, id, coordinate)
}
