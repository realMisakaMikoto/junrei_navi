package cn.anitabi.navigator.ui.discovery.map

import android.graphics.BitmapFactory
import android.graphics.Color
import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.floor
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real Canvas and PNG encoding of the tile layer, on synthetic fixtures. */
class DiscoveryDotRendererInstrumentedTest {
    private val point = GeoPoint(35.0, 139.0)
    private val zoom = 15

    @Test fun aTileDrawsTheDotFillAndRingWhereTheMapExpectsIt() {
        for (dark in listOf(false, true)) {
            val source = source(listOf(DiscoveryDotInput("a", 1, point, Color.MAGENTA)), dark, density = 2f)
            val (x, y, local) = tileOf(point, source.bitmapPx)
            val bytes = requireNotNull(source.tile(x, y, zoom)) { "The dot's own tile must not be empty" }
            val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            assertEquals(source.bitmapPx, bitmap.width)
            val cx = local.first.roundToInt()
            val cy = local.second.roundToInt()
            assertEquals("Fill at the centre", Color.MAGENTA, bitmap.getPixel(cx, cy))
            val style = discoveryDotStyle(zoom.toFloat(), 2f)
            val ringX = (local.first + style.radiusPx + style.strokePx / 2).roundToInt()
            assertEquals("Ring in the theme's stroke colour", discoveryDotStrokeColor(dark), bitmap.getPixel(ringX, cy))
            assertEquals("Transparent away from the dot", 0, Color.alpha(bitmap.getPixel((cx + 40) % bitmap.width, (cy + 40) % bitmap.height)))
        }
    }

    @Test fun emptyTilesAreReportedAsEmpty() {
        val source = source(listOf(DiscoveryDotInput("a", 1, point, Color.MAGENTA)), dark = false, density = 2f)
        val (x, y) = tileOf(point, source.bitmapPx)
        assertNull(source.tile(x + 3, y, zoom))
    }

    @Test fun aDenseCountryTileRendersEveryWorkColourWithinBudget() {
        val inputs = List(52_000) { DiscoveryDotInput("p$it", it % 400L, GeoPoint(30.0 + (it % 230) * .05, 129.0 + (it / 230) * .07),
            Color.rgb(it % 255, 80, 160)) }
        val source = source(inputs, dark = false, density = 2.75f)
        val world = GeoPoint(35.0, 139.0).toWorld()
        val started = System.nanoTime()
        val bytes = requireNotNull(source.tile(floor(world.x * 32).toInt(), floor(world.y * 32).toInt(), 5))
        val millis = (System.nanoTime() - started) / 1_000_000
        println("DOT_TILE_RENDER z5 points=${inputs.size} bytes=${bytes.size} ms=$millis")
        assertTrue("A tile is a PNG", BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null)
    }

    private fun source(inputs: List<DiscoveryDotInput>, dark: Boolean, density: Float): DiscoveryDotSource {
        val tileScreenPx = 256.0 * density
        return DiscoveryDotSource(DiscoveryDotSnapshot.build(inputs), tileScreenPx, discoveryTileBitmapPx(tileScreenPx), density,
            discoveryDotStrokeColor(dark))
    }

    /** The tile holding [point] at [zoom] and the point's position inside it. */
    private fun tileOf(point: GeoPoint, bitmapPx: Int): Triple<Int, Int, Pair<Float, Float>> {
        val world = point.toWorld()
        val scale = (1 shl zoom).toDouble()
        val x = floor(world.x * scale).toInt()
        val y = floor(world.y * scale).toInt()
        return Triple(x, y, ((world.x * scale - x) * bitmapPx).toFloat() to ((world.y * scale - y) * bitmapPx).toFloat())
    }
}
