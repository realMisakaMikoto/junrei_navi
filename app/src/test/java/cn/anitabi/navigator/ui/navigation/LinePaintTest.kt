package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.design.DarkAppColors
import cn.anitabi.navigator.ui.design.LightAppColors
import cn.anitabi.navigator.ui.design.WorkColors
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinePaintTest {
    private val here = GeoPoint(35.0, 139.0)

    private fun ride(line: String?, color: String? = null, words: String? = null, type: String = "RAIL") =
        TransitLegDetails(vehicleMode = type, line = line, lineColor = color, lineTextColor = words)

    private fun paints(vararg rides: TransitLegDetails) = TripPaints(rides.map(::legOf))

    private fun legOf(ride: TransitLegDetails) = TourLeg(
        from = here, to = here, mode = TravelMode.TRANSIT, geometry = emptyList(), steps = emptyList(),
        distanceMeters = 0.0, durationSeconds = 0.0, source = "TEST", transit = ride,
    )

    @Test
    fun `a line has the colours of its signs`() {
        val chuo = ride("中央线", "#f25210", "#000000")
        assertEquals(LinePaint(0xFFF25210.toInt(), 0xFF000000.toInt()), paints(chuo).of(chuo))
    }

    @Test
    fun `words that could not be read on their ground are written in another colour`() {
        val yellow = ride("A", "#ffd400", "#ffffff")
        val navy = ride("B", "#11385b")
        val paints = paints(yellow, navy)
        assertEquals(0xFF242426.toInt(), paints.of(yellow)?.words)
        assertEquals(0xFFFFFFFF.toInt(), paints.of(navy)?.words)
    }

    @Test
    fun `railways without a colour get one each, and always the same one`() {
        val rides = List(OWN_LINE_GROUNDS.size) { ride("线路$it") }
        val paints = paints(*rides.toTypedArray())
        val grounds = rides.map { requireNotNull(paints.of(it)).ground }
        assertEquals("no two alike", rides.size, grounds.toSet().size)
        assertEquals("the same on another trip", paints(ride("线路0")).of(ride("线路0")), paints(ride("线路0"), ride("别的线")).of(ride("线路0")))
        assertEquals("both ways", paints.of(rides[0]), paints.of(rides[0].copy(direction = "回程")))
    }

    @Test
    fun `a railway without a colour gets none like that of another line of the trip`() {
        val others = listOf("#ff6900", "#d63a4a", "#30a05c").mapIndexed { index, color -> ride("有色$index", color) }
        val plain = List(OWN_LINE_GROUNDS.size - others.size) { ride("线路$it") }
        val paints = paints(*(others + plain).toTypedArray())
        plain.forEach { line ->
            val ground = requireNotNull(paints.of(line)).ground
            others.forEach { assertTrue("$line", colorDistance(ground, requireNotNull(paints.of(it)).ground) >= LEAST_DISTANCE) }
        }
        OWN_LINE_GROUNDS.forEachIndexed { index, ground ->
            assertTrue("easy to tell apart", OWN_LINE_GROUNDS.drop(index + 1).all { colorDistance(it, ground) >= LEAST_DISTANCE })
        }
    }

    @Test
    fun `more lines than colours still have one`() {
        val rides = List(OWN_LINE_GROUNDS.size + 3) { ride("线路$it") }
        val paints = paints(*rides.toTypedArray())
        assertTrue(rides.all { paints.of(it) != null })
    }

    @Test
    fun `white is no colour of a line, and a bus without one is drawn as the way`() {
        val white = ride("芦屋市内线", "#ffffff", "#000000", type = "BUS")
        val plain = ride("12路", type = "BUS")
        val kyoto = ride("206", "#f19049", "#ffffff", type = "BUS")
        val paints = paints(white, plain, kyoto, ride("山阳线", "#fefefe"))
        assertNull(paints.of(white))
        assertNull(paints.of(plain))
        assertEquals(0xFFF19049.toInt(), paints.of(kyoto)?.ground)
        assertTrue("a railway gets one of the app's", paints.of(ride("山阳线", "#fefefe"))?.ground in OWN_LINE_GROUNDS)
        assertNull("nonsense is no colour", paints(ride("x", "#12", type = "FERRY")).of(ride("x", "#12", type = "FERRY")))
    }

    @Test
    fun `the app's own colours can be seen in both themes and are not taken for the way`() {
        listOf(LightAppColors, DarkAppColors).forEach { theme ->
            OWN_LINE_GROUNDS.forEach { ground ->
                assertTrue(WorkColors.contrast(ground, theme.surface.toArgb()) >= WorkColors.MIN_CONTRAST)
                assertEquals("so the map draws it as it is", ground, WorkColors.legible(ground, theme.isDark))
                listOf(theme.location, theme.inkFaint).forEach { way ->
                    assertTrue(colorDistance(ground, way.toArgb()) > 70)
                }
            }
        }
        OWN_LINE_GROUNDS.forEach { assertTrue(WorkColors.contrast(it, 0xFFFFFFFF.toInt()) >= WorkColors.MIN_CONTRAST) }
        assertNotEquals("black is lightened on the dark map", 0xFF000000.toInt(), WorkColors.legible(0xFF000000.toInt(), dark = true))
    }
}
