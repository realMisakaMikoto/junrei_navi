package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All around the equator, where a thousandth of a degree is 111.19 m both ways. */
class RouteLineTest {
    private val corner = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.001, 0.0), GeoPoint(0.001, 0.001)))

    @Test fun pointOfTheNextTurnIsLocatedAlongThePolyline() {
        val halfway = requireNotNull(corner.pointAt(corner.lengthMeters / 2))
        assertEquals(.001, halfway.latitude, 1e-8)
        assertEquals(0.0, halfway.longitude, 1e-8)
        assertNull(corner.pointAt(corner.lengthMeters + 1))
        assertNull(RouteLine(emptyList()).pointAt(0.0))
        val wrap = RouteLine(listOf(GeoPoint(0.0, 179.99), GeoPoint(0.0, -179.99)))
        assertEquals(180.0, kotlin.math.abs(wrap.pointAt(wrap.lengthMeters * .5)!!.longitude), 1e-7)
    }

    @Test
    fun `a position is found on the line with the way behind it and the way it goes there`() {
        val north = requireNotNull(corner.locate(GeoPoint(0.0005, 0.0001)))
        assertEquals(55.6, north.alongMeters, 0.1)
        assertEquals(11.1, north.offsetMeters, 0.1)
        assertEquals(222.4, north.lengthMeters, 0.1)
        assertEquals(166.8, north.leftMeters, 0.1)
        assertEquals(0f, north.bearingDegrees, 0.1f)
        assertEquals(0, north.segmentIndex)

        val east = requireNotNull(corner.locate(GeoPoint(0.0011, 0.0005)))
        assertEquals(166.8, east.alongMeters, 0.1)
        assertEquals(90f, east.bearingDegrees, 0.1f)
        assertEquals(1, east.segmentIndex)
    }

    @Test
    fun `beyond its ends the line ends`() {
        assertEquals(0.0, requireNotNull(corner.locate(GeoPoint(-0.01, 0.0))).alongMeters, 0.0)
        assertEquals(0.0, requireNotNull(corner.locate(GeoPoint(0.001, 0.01))).leftMeters, 1e-6)
    }

    @Test
    fun `a street crosses the date line the short way in either direction`() {
        for (sign in listOf(1.0, -1.0)) {
            val start = GeoPoint(0.0, sign * 179.999)
            val end = GeoPoint(0.0, -sign * 179.999)
            val beside = GeoPoint(0.0001, -sign * 179.9995)
            val found = requireNotNull(RouteLine(listOf(start, end)).locate(beside))
            val bearing = if (sign > 0) 90f else 270f

            assertEquals(166.8, found.alongMeters, 0.1)
            assertEquals(55.6, found.leftMeters, 0.1)
            assertEquals(11.1, found.offsetMeters, 0.1)
            assertEquals(beside.longitude, found.point.longitude, 1e-9)
            assertEquals(bearing, found.bearingDegrees, 0.1f)
            assertEquals(bearing, bearingBetween(start, end), 0.1f)
        }
    }

    @Test
    fun `a street never goes through a position on the other side of the earth`() {
        val acrossDateLine = RouteLine(listOf(GeoPoint(0.0, 179.999), GeoPoint(0.0, -179.999)))
        val acrossGreenwich = RouteLine(listOf(GeoPoint(0.0, -0.001), GeoPoint(0.0, 0.001)))
        assertTrue(requireNotNull(acrossDateLine.locate(GeoPoint(0.0, 0.0))).offsetMeters > 19_000_000.0)
        assertTrue(requireNotNull(acrossGreenwich.locate(GeoPoint(0.0, 180.0))).offsetMeters > 19_000_000.0)
    }

    @Test
    fun `both names of the date line at the same place give no extra direction`() {
        val street = RouteLine(listOf(GeoPoint(0.0, 180.0), GeoPoint(0.0, -180.0), GeoPoint(0.0, -179.999)))
        assertEquals(2, street.points.size)
        assertEquals(90f, requireNotNull(street.locate(GeoPoint(0.0, -180.0))).bearingDegrees, 0.1f)
    }

    @Test
    fun `splitting a street at its end on the date line keeps the longitude of that end`() {
        for (sign in listOf(1.0, -1.0)) {
            val start = GeoPoint(0.0, sign * 179.9990234375)
            val end = GeoPoint(0.0, -sign * 180.0)
            val street = RouteLine(listOf(start, end))
            val (passed, ahead) = street.splitAt(requireNotNull(street.locate(end)))

            assertEquals(end, passed.last())
            assertEquals(listOf(end), ahead.distinct())
        }
    }

    @Test
    fun `projecting from the other name of the date line leaves only the street end ahead`() {
        for (sign in listOf(1.0, -1.0)) {
            val start = GeoPoint(0.0, sign * 179.9988)
            val end = GeoPoint(0.0, -sign * 180.0)
            val street = RouteLine(listOf(start, end))
            for ((latitude, offset) in listOf(0.0 to 0.0, 0.0001 to 11.1)) {
                val found = requireNotNull(street.locate(GeoPoint(latitude, -end.longitude)))
                val (passed, ahead) = street.splitAt(found)

                assertEquals(offset, found.offsetMeters, 0.1)
                assertEquals(end, passed.last())
                assertEquals(listOf(end), ahead.distinct())
            }
        }
    }

    @Test
    fun `a street near either pole is still short across the date line`() {
        for (latitude in listOf(89.9, -89.9)) {
            val street = RouteLine(listOf(GeoPoint(latitude, 179.9), GeoPoint(latitude, -179.9)))
            val found = requireNotNull(street.locate(GeoPoint(latitude, 180.0)))
            assertEquals(19.4, found.alongMeters, 0.1)
            assertEquals(0.0, found.offsetMeters, 0.1)
        }
    }

    @Test
    fun `a street used there and back keeps the user on the passage they are on`() {
        val thereAndBack = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.002, 0.0), GeoPoint(0.002, 0.00002), GeoPoint(0.0, 0.00002)))
        val halfWay = GeoPoint(0.001, 0.00001)

        val goingThere = requireNotNull(thereAndBack.locate(halfWay, aroundMeters = 100.0))
        val comingBack = requireNotNull(thereAndBack.locate(halfWay, aroundMeters = 330.0))

        assertEquals(111.2, goingThere.alongMeters, 0.5)
        assertEquals(0f, goingThere.bearingDegrees, 0.1f)
        assertEquals(335.8, comingBack.alongMeters, 0.5)
        assertEquals(180f, comingBack.bearingDegrees, 0.1f)
    }

    /** A street a route turns back on is often drawn as one line, so both passages lie equally near. */
    @Test
    fun `behind a turn back the user is on the way back`() {
        val upAndDown = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.002, 0.0), GeoPoint(0.0, 0.0)))
        val afterTheTurn = GeoPoint(0.0015, 0.0)

        val comingBack = requireNotNull(upAndDown.locate(afterTheTurn, aroundMeters = 195.0, furthestMeters = 222.0))
        assertEquals(278.0, comingBack.alongMeters, 0.5)
        assertEquals(180f, comingBack.bearingDegrees, 0.1f)
        val goingThere = requireNotNull(upAndDown.locate(afterTheTurn, aroundMeters = 160.0, furthestMeters = 195.0))
        assertEquals("a position may stray, also close before the turn", 166.8, goingThere.alongMeters, 0.5)
        val turnedEarly = requireNotNull(upAndDown.locate(afterTheTurn, aroundMeters = 170.0, furthestMeters = 200.0))
        assertEquals("near its end many turn back", 278.0, turnedEarly.alongMeters, 0.5)
        val wentBack = requireNotNull(upAndDown.locate(GeoPoint(0.0005, 0.0), aroundMeters = 60.0, furthestMeters = 185.0))
        assertEquals("not that far from it", 55.6, wentBack.alongMeters, 0.5)
    }

    @Test
    fun `whoever goes back where the route does not is found where they are`() {
        val wentBack = requireNotNull(corner.locate(GeoPoint(0.0004, 0.0), aroundMeters = 60.0, furthestMeters = 130.0))
        assertEquals("the route does not come by there again", 44.5, wentBack.alongMeters, 0.5)

        val block = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001), GeoPoint(0.0002, 0.001), GeoPoint(0.0002, 0.0005), GeoPoint(0.0, 0.0005), GeoPoint(0.0, 0.002))
        val roundTheBlock = requireNotNull(RouteLine(block).locate(GeoPoint(0.0, 0.0007), aroundMeters = 90.0, furthestMeters = 180.0))
        assertEquals("it comes by there again, but the same way", 77.8, roundTheBlock.alongMeters, 0.5)
        // A little to the east of north the first time, a little to the west of it the second.
        val bend = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.001, 0.00002), GeoPoint(0.001, 0.0002), GeoPoint(0.0005, 0.0002), GeoPoint(0.0005, 0.00002), GeoPoint(0.002, 0.0))
        val northAgain = requireNotNull(RouteLine(bend).locate(GeoPoint(0.0007, 0.0), aroundMeters = 90.0, furthestMeters = 180.0))
        assertEquals("nearly the same way", 77.8, northAgain.alongMeters, 0.5)

        val nextStreet = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.002, 0.0), GeoPoint(0.002, 0.0002), GeoPoint(0.0, 0.0002)))
        val inTheFirst = requireNotNull(nextStreet.locate(GeoPoint(0.0015, 0.00005), aroundMeters = 240.0, furthestMeters = 240.0))
        assertEquals("the way back is another street", 166.8, inTheFirst.alongMeters, 0.5)
    }

    /** The user has been further along the way back, and is seen on it a little further up again. */
    @Test
    fun `whoever goes up again on the way back is not put back to the way up`() {
        val upAndDown = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.002, 0.0), GeoPoint(0.0, 0.0)))

        val upAgain = requireNotNull(upAndDown.locate(GeoPoint(0.0015, 0.0), aroundMeters = 285.0, furthestMeters = 320.0))

        assertEquals(278.0, upAgain.alongMeters, 0.5)
    }

    @Test
    fun `a user who cut a corner is found where they are, not where they were`() {
        val detour = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.01, 0.0), GeoPoint(0.01, 0.002), GeoPoint(0.0, 0.002)))

        val found = requireNotNull(detour.locate(GeoPoint(0.001, 0.002), aroundMeters = 111.0))

        assertEquals("straight across to the way back", 2, found.segmentIndex)
        assertEquals(0.0, found.offsetMeters, 0.1)
    }

    @Test
    fun `repeated points give no direction of their own`() {
        val repeated = RouteLine(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001), GeoPoint(0.0, 0.001)))
        assertEquals(2, repeated.points.size)
        assertEquals(90f, requireNotNull(repeated.locate(GeoPoint(0.0, 0.0))).bearingDegrees, 0.1f)
    }

    @Test
    fun `a line of one point or none still answers`() {
        assertNull(RouteLine(emptyList()).locate(GeoPoint(0.0, 0.0)))
        val single = requireNotNull(RouteLine(listOf(GeoPoint(0.0, 0.0))).locate(GeoPoint(0.001, 0.0)))
        assertEquals(111.2, single.offsetMeters, 0.1)
        assertEquals(0.0, single.lengthMeters, 0.0)
    }

    @Test
    fun `the line is split where the user is`() {
        val (passed, ahead) = corner.splitAt(requireNotNull(corner.locate(GeoPoint(0.001, 0.0005))))
        assertEquals(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.001, 0.0)), passed.dropLast(1))
        assertEquals(passed.last(), ahead.first())
        assertEquals(listOf(GeoPoint(0.001, 0.001)), ahead.drop(1))
        assertEquals(0.0005, ahead.first().longitude, 1e-9)
    }

    @Test
    fun `directions are counted clockwise from north`() {
        val origin = GeoPoint(0.0, 0.0)
        assertEquals(0f, bearingBetween(origin, GeoPoint(0.001, 0.0)), 0.1f)
        assertEquals(90f, bearingBetween(origin, GeoPoint(0.0, 0.001)), 0.1f)
        assertEquals(180f, bearingBetween(origin, GeoPoint(-0.001, 0.0)), 0.1f)
        assertTrue(bearingBetween(origin, GeoPoint(0.0, -0.001)) in 269f..271f)
    }
}
