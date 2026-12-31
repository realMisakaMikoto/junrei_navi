package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class StreetDrawingTest {
    private val west = GeoPoint(31.22, 121.45)
    private val east = GeoPoint(31.22, 121.4502)
    private val across = GeoPoint(31.22009, 121.45)
    private val leg = TourLeg(across, east, TravelMode.WALK, listOf(west, east, west),
        emptyList(), 38.0, 30.0, "TEST_ONLY")
    private val map = RouteMapContent(emptyList(), listOf(leg))

    @Test fun noInventedConnectorAndProgressSplitsOnTheReturnPass() {
        assertFalse(map.isDotted(leg))
        assertEquals(emptyList<GeoPoint>() to listOf(west, east, west), leg.drawnParts(null))
        val halfway = GeoPoint(31.22, 121.4501)
        val route = RouteLine(leg.geometry)
        val returnPass = requireNotNull(route.firstPassage(halfway, route.lengthMeters * .6))
        val (passed, ahead) = leg.drawnParts(returnPass)
        assertEquals(1, returnPass.segmentIndex)
        assertEquals(listOf(west, east), passed.dropLast(1))
        assertEquals(halfway.latitude, passed.last().latitude, 1e-10)
        assertEquals(halfway.longitude, passed.last().longitude, 1e-10)
        assertEquals(listOf(passed.last(), west), ahead)
        assertEquals(4f, RoutePart.PASSED.width)
        assertEquals(7f, RoutePart.AHEAD.width)
    }

    @Test fun noShapeIsOnlyADottedHintAndCoincidentEndsMakeNoLine() {
        val missing = leg.copy(geometry = emptyList())
        assertTrue(map.isDotted(missing))
        assertEquals(listOf(across, east), missing.drawnPoints())
        assertEquals(listOf(east), missing.copy(from = east).drawnPoints().withoutConsecutiveDuplicates())
        assertTrue(map.copy(transit = true).isDotted(leg))
        assertEquals(4.5f, RoutePart.PLAIN.dotWidth)
    }

    @Test fun bothRenderersReceiveTheSameLevelsColorsAndSplitWithoutInventingGeometry() {
        val theme = RouteColors(0xffab1245.toInt(), 0xff123456.toInt(), 0, 0, false)
        val points = listOf(PilgrimagePoint("a", "A", west), PilgrimagePoint("b", "B", east))
        val other = leg.copy(geometry = emptyList(), destinationPointId = "b")
        val plan = RouteMapContent(points, listOf(leg, leg, other, leg), firstNumber = 3, reachedIds = setOf("a"))
        val drawing = plan.drawing(theme, legUnderWay = 1)
        assertEquals(listOf(RoutePart.PASSED, RoutePart.LATER), drawing.quiet.map { it.part })
        assertTrue(drawing.quiet.all { it.color == theme.quiet })
        assertEquals(RouteStroke(listOf(across, east), RoutePart.NEXT, true, theme.way), drawing.lines.single())
        assertEquals(listOf(RoutePin("a", west, 3, -2), RoutePin("b", east, 4, 1)), drawing.pins)
        val at = requireNotNull(RouteLine(leg.geometry).firstPassage(east, 0.0))
        val progress = plan.progress(theme, 1, at)
        assertEquals(RouteStroke(listOf(west, east), RoutePart.PASSED, false, theme.quiet), progress.passed)
        assertEquals(RouteStroke(listOf(east, west), RoutePart.AHEAD, false, theme.way), progress.ahead)
        assertEquals(RouteProgress(), plan.progress(theme, 4, null))
        assertTrue(plan.copy(numbered = false).drawing(theme, null).pins.all { it.number == null })
    }

    @Test fun independentIdsAcrossTenMetresAndAtTheSameLocation() {
        val points = listOf(PilgrimagePoint("a", "A", west), PilgrimagePoint("b", "B", across),
            PilgrimagePoint("c", "C", across))
        val numbered = RouteMapContent(points, reachedIds = setOf("b"))
        assertEquals(10.01, TourOptimizer.haversineMeters(west, across), .02)
        // A measured screen fixture in physical px, density 2. Never cluster IDs by metres.
        fun hit(y: Float, separation: Float): List<String> = numbered.stopsAtTap(48f) {
            abs(y - if (it == 0) 300f else 300f - separation)
        }.map { points[it].id }
        assertEquals(listOf("a"), hit(300f, 80f))
        assertEquals(listOf("c", "b"), hit(220f, 80f))
        assertEquals(listOf("c", "b", "a"), hit(290f, 10f))
        assertEquals(listOf("a", "c", "b"), hit(300f, 10f))
        assertTrue(hit(349f, 10f).isEmpty())
        assertEquals(listOf(west, across, across), numbered.stops.map { it.coordinate })
    }
}
