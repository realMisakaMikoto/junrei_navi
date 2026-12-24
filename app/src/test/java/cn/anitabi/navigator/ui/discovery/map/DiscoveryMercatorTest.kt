package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryMercatorTest {
    private val tokyo = GeoPoint(35.6812, 139.7671)

    @Test fun worldCoordinatesRoundTrip() {
        listOf(tokyo, GeoPoint(0.0, 0.0), GeoPoint(-33.86, 151.21), GeoPoint(64.1, -21.9), GeoPoint(10.0, 179.99)).forEach {
            val back = it.toWorld().toGeo()
            assertEquals(it.latitude, back.latitude, 1e-9)
            assertEquals(it.longitude, back.longitude, 1e-9)
        }
    }

    @Test fun distancesAndMidpointsTakeTheShortWayRoundTheWorld() {
        val west = GeoPoint(0.0, 179.0)
        val east = GeoPoint(0.0, -179.0)
        assertEquals(2.0 / 360.0, worldDistance(west, east), 1e-9)
        assertEquals(180.0, kotlin.math.abs(worldMidpoint(west, east).longitude), 1e-9)
        assertEquals(10.0, worldMidpoint(GeoPoint(0.0, 0.0), GeoPoint(0.0, 20.0)).longitude, 1e-9)
    }

    @Test fun worldScaleIsMeasuredThroughAnyRotation() {
        listOf(0f, 37f, 90f, 180f, 270f).forEach { bearing ->
            listOf(3f, 12.5f, 20f).forEach { zoom ->
                val measured = measuredWorldPixelsAtZoomZero(tokyo, zoom, projector(tokyo, zoom, bearing))
                assertNotNull(measured)
                assertEquals(WORLD_AT_ZERO, measured!!, WORLD_AT_ZERO * 1e-6)
            }
        }
    }

    @Test fun unmeasurableProjectionGivesNoScale() {
        assertEquals(null, measuredWorldPixelsAtZoomZero(tokyo, 10f) { ScreenPoint(5f, 5f) })
    }

    @Test fun contentCentredCenterPutsTheTargetInTheContentAtEveryBearing() {
        val content = ScreenRect(0f, 120f, 1080f, 1200f)
        listOf(0f, 90f, 180f, 270f, 33f).forEach { bearing ->
            val center = contentCentredCenter(tokyo, 16f, bearing, content, WIDTH, HEIGHT, WORLD_AT_ZERO)
            val onScreen = projector(center, 16f, bearing)(tokyo)
            assertEquals("x at $bearing", content.center.x, onScreen.x, .5f)
            assertEquals("y at $bearing", content.center.y, onScreen.y, .5f)
        }
    }

    @Test fun placesAreWorkedOutWhereTheMapWouldShowThem() {
        // The room above the card, so the middle of the camera is not the middle of the screen.
        val middle = ScreenPoint(540f, 610f)
        listOf(0f, 33f, 90f, 180f, 270f).forEach { bearing ->
            listOf(2f, 12.5f, 20f).forEach { zoom ->
                val shown = projector(tokyo, zoom, bearing)
                val answer = flatProjector(DiscoveryCameraPosition(tokyo, zoom, bearing), middle, WORLD_AT_ZERO)
                // A few hundred pixels away in every direction, whatever the zoom.
                val reach = .3 / 2.0.pow(zoom.toDouble())
                listOf(0.0 to 0.0, reach to 0.0, -reach to reach, 0.0 to -reach).forEach { (dx, dy) ->
                    val place = tokyo.toWorld().let { WorldPoint(it.x + dx, it.y + dy) }.toGeo()
                    val expected = shown(place).let { ScreenPoint(it.x - WIDTH / 2f + middle.x, it.y - HEIGHT / 2f + middle.y) }
                    assertEquals("x at $bearing and zoom $zoom", expected.x, answer(place).x, .5f)
                    assertEquals("y at $bearing and zoom $zoom", expected.y, answer(place).y, .5f)
                }
            }
        }
    }

    @Test fun aPlaceBeyondTheDateLineIsWorkedOutBesideTheMiddle() {
        val fiji = DiscoveryCameraPosition(GeoPoint(-17.0, 179.0), 5f)
        val middle = ScreenPoint(500f, 500f)
        val samoa = flatProjector(fiji, middle, WORLD_AT_ZERO)(GeoPoint(-17.0, -179.0))
        assertEquals("Two degrees further east", 500f + (2.0 / 360.0 * WORLD_AT_ZERO * 32).toFloat(), samoa.x, .5f)
        assertEquals(500f, samoa.y, .5f)
    }

    @Test fun centredContentNeedsNoOffset() {
        val content = ScreenRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat())
        assertTrue(contentCentredCenter(tokyo, 16f, 45f, content, WIDTH, HEIGHT, WORLD_AT_ZERO) === tokyo)
    }

    /** A flat, untilted SDK projection with the camera at [center] rotated to [bearing]. */
    private fun projector(center: GeoPoint, zoom: Float, bearing: Float): (GeoPoint) -> ScreenPoint {
        val origin = center.toWorld()
        val scale = WORLD_AT_ZERO * 2.0.pow(zoom.toDouble())
        val radians = Math.toRadians(bearing.toDouble())
        return { point ->
            val world = point.toWorld()
            val wx = (world.x - origin.x) * scale
            val wy = (world.y - origin.y) * scale
            ScreenPoint(
                (WIDTH / 2.0 + wx * cos(radians) + wy * sin(radians)).toFloat(),
                (HEIGHT / 2.0 - wx * sin(radians) + wy * cos(radians)).toFloat(),
            )
        }
    }

    private companion object {
        const val WORLD_AT_ZERO = 256.0 * 2.75
        const val WIDTH = 1080
        const val HEIGHT = 2400
    }
}
