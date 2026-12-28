package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ScenePictureLayoutTest {
    private val screen = ScreenRect(0f, 0f, 390f, 480f)
    private fun dot(id: Int, x: Int, y: Int) = DiscoveryVisibleDot("$id", 2, ScreenPoint(x.toFloat(), y.toFloat()))
    private fun layout(vararg places: DiscoveryVisibleDot): List<ScenePictureRow> {
        val info = places.associate { it.id to DiscoveryMapPoint(
            it.id, it.subjectId, GeoPoint(35.0, 135.0), "镜头", 55, if (it.id == "0") null else "pic",
        ) }
        return arrangeScenePictures(places.toList(), info, screen, 1f)
    }

    @Test fun threeLensesSwitchFromStripToIndividualFrames() {
        val dots = arrayOf(dot(1, 155, 211), dot(2, 169, 213), dot(3, 181, 211))
        val groups = layout(*dots)
        assertEquals(1, groups.size)
        assertEquals(dots.map { it.screen }, groups.single().pictures.map { it.anchor })
        assertTrue(groups.none { g -> dots.any { g.bounds.contains(it.screen) } })
        val spaced = layout(dot(1, 76, 212), dot(2, 185, 199), dot(3, 308, 215))
        assertEquals(3, spaced.size)
        assertTrue(spaced.all { it.pictures.size == 1 })
    }

    @Test fun missingFramesDoNotCreateEmptyBoxesAndTheRestStayWithinTheMap() {
        val result = layout(dot(0, 25, 180), dot(2, 0, 0), dot(3, 389, 479))
        assertEquals(setOf("2", "3"), result.flatMap { it.pictures }.map { it.place.id }.toSet())
        assertTrue(result.all { it.bounds.left >= 0 && it.bounds.top >= 0 && it.bounds.bottom < 480 && it.bounds.right < 390 })
    }

    @Test fun denseScreensRetainEveryFrameWithNoOverlappingRows() {
        val random = Random(805)
        repeat(50) {
            val dots = Array(100) { dot(it + 1, random.nextInt(390), random.nextInt(480)) }
            val rows = layout(*dots)
            assertEquals(100, rows.flatMap { it.pictures }.distinct().size)
            rows.forEach { row -> assertFalse(rows.any { it !== row && row.bounds.intersects(it.bounds) }) }
        }
    }
}
