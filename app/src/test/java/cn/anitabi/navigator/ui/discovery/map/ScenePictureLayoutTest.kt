package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ScenePictureLayoutTest {
    private val screen = ScreenRect(0f, 0f, 390f, 480f)
    private fun dot(id: Int, x: Int, y: Int) = DiscoveryVisibleDot("$id", 2, ScreenPoint(x.toFloat(), y.toFloat()))
    private fun layout(
        vararg places: DiscoveryVisibleDot,
        content: ScreenRect = screen,
        density: Float = 1f,
        focused: String? = null,
        chosen: Set<String> = emptySet(),
        controls: List<ScreenRect> = emptyList(),
    ): List<ScenePicture> {
        val info = places.associate { it.id to DiscoveryMapPoint(
            it.id, it.subjectId, GeoPoint(35.0, 135.0), "镜头", 55, if (it.id == "0") null else "/points/${it.id}.jpg",
        ) }
        return arrangeScenePictures(places.toList(), info, content, density, focused, chosen, controls)
    }

    @Test fun oneMarkerOrManyUseTheSameCompactFrameAboveEachPin() {
        val first = dot(1, 155, 211)
        val single = layout(first).single()
        val crowded = layout(first, dot(2, 169, 213), dot(3, 181, 211))
        assertEquals(ScreenRect(129f, 163f, 181f, 203f), single.bounds)
        assertEquals(single, crowded.single { it.place.id == "1" })
        assertEquals(3, crowded.size)
        assertTrue(crowded.all { it.bounds.intersects(single.bounds) && !it.bounds.contains(it.anchor) })
        val front = exposedPictures(crowded, 1f).single()
        assertEquals(3, front.neighbors(crowded).size)
        val spaced = layout(dot(1, 76, 212), dot(2, 185, 199), dot(3, 308, 215))
        assertTrue(spaced.all { it.neighbors(spaced) == listOf(it.place) })
        (crowded + spaced).forEach {
            assertEquals(52f, it.bounds.right - it.bounds.left, 0f)
            assertEquals(40f, it.bounds.bottom - it.bounds.top, 0f)
            assertEquals(it.anchor.y - 8f, it.bounds.bottom, 0f)
        }
    }

    @Test fun missingFramesAndOffscreenPinsDoNotCreateBoxesAndTheRestStayInsideTheMap() {
        val result = layout(dot(0, 25, 180), dot(2, 0, 0), dot(3, 389, 479), dot(4, 100, 500))
        assertEquals(setOf("2", "3"), result.map { it.place.id }.toSet())
        assertTrue(result.all { it.bounds.left >= 0 && it.bounds.top >= 0 && it.bounds.bottom < 480 && it.bounds.right < 390 })
        assertTrue(result.single { it.place.id == "2" }.bounds.top > 0)
        assertTrue(layout(dot(1, 50, 5), content = ScreenRect(0f, 0f, 300f, 44f)).isEmpty())
        assertTrue(layout(dot(1, 50, 180), controls = listOf(screen)).isEmpty())
    }

    @Test fun measuredTripPillStackedControlsAndMapAttributionStayClear() {
        val buttons = listOf(
            ScreenRect(116f, 1467f, 404f, 1593f), ScreenRect(116f, 1324f, 612f, 1451f),
            ScreenRect(922f, 1338f, 1048f, 1593f), ScreenRect(922f, 88f, 1048f, 214f),
        )
        val result = layout(
            dot(1, 230, 1610), dot(2, 302, 1545), dot(3, 1000, 1550), dot(4, 1010, 178), dot(5, 17, 1620),
            content = ScreenRect(0f, 80f, 1080f, 1625f), density = 2.625f, controls = buttons,
        )
        assertEquals(5, result.size)
        val blocked = buttons + ScreenRect(0f, 1530f, 100f, 1625f)
        result.forEach { shot -> assertFalse(blocked.any(shot.bounds::intersects)) }
    }

    @Test fun coincidentPinsStayReachableAndFocusedThenSelectedPicturesComeFirst() {
        val dots = Array(104) { dot(it + 1, 186, 240) }
        val shots = layout(*dots, focused = "98", chosen = setOf("16"))
        assertEquals(104, shots.size)
        val drawn = exposedPictures(shots, 1f)
        assertEquals(1, drawn.size)
        assertEquals("98", drawn.first().place.id)
        assertEquals("16", drawn.first().neighbors(shots)[1].id)
        val neighbors = drawn.first().neighbors(shots)
        assertEquals("98", neighbors.first().id)
        assertEquals(dots.map { it.id }.toSet(), neighbors.map { it.id }.toSet())
    }

    @Test fun keepThumbnailsApartAndRevealTheNextWhenTheFrontChanges() {
        val back = layout(dot(1, 150, 230)).single()
        val left = layout(dot(2, 130, 230)).single()
        val right = layout(dot(3, 170, 230)).single()
        val pile = listOf(back, left, right)
        assertEquals(listOf(right), exposedPictures(pile, 1f))
        assertEquals(listOf(left), exposedPictures(pile.dropLast(1), 1f))
        assertTrue(back.place in left.neighbors(pile))
        assertEquals(listOf(right), exposedPictures(listOf(back, right), 1f))
    }

    @Test fun aFocusGetsTheOnlyPreviewAndTheStreetHasAtMostFour() {
        val dots = Array(12) { dot(it + 1, 55 + it % 4 * 90, 95 + it / 4 * 95) }
        val pictures = layout(*dots)
        assertEquals(4, streetPictures(pictures, 1f, null, emptySet()).size)
        assertEquals(listOf("1"), streetPictures(pictures, 1f, "1", setOf("3")).map { it.place.id })
        assertEquals(setOf("2", "7"), streetPictures(pictures, 1f, null, setOf("2", "7")).map { it.place.id }.toSet())
    }

    @Test fun aBusyStreetStillLeavesEnoughOfEachThumbnailToIdentifyIt() {
        val street = Array(20) { dot(it + 1, 45 + it * 15, 228) }
        val shots = layout(*street)
        val shown = exposedPictures(shots, 1f)
        assertTrue(shown.size < street.size / 2)
        assertTrue(shown.zipWithNext().all { (a, b) -> kotlin.math.abs(a.bounds.left - b.bounds.left) >= 34f })
        assertEquals(street.map { it.id }.toSet(), shown.flatMap { it.neighbors(shots) }.map { it.id }.toSet())
    }

    @Test fun everyPinKeepsItsCoordinateAndIsReachableEvenInCrowds() {
        val random = Random(805)
        val buttons = listOf(ScreenRect(40f, 402f, 195f, 461f), ScreenRect(323f, 356f, 380f, 461f))
        repeat(30) {
            val dots = Array(100) { dot(it + 1, random.nextInt(390), random.nextInt(480)) }
            val shots = layout(*dots, controls = buttons)
            assertEquals(dots.associate { it.id to it.screen }, shots.associate { it.place.id to it.anchor })
            assertTrue(shots.none { buttons.any(it.bounds::intersects) })
            val exposed = exposedPictures(shots, 1f)
            assertTrue(shots.all { shot -> exposed.any { it.bounds.intersects(shot.bounds) } })
        }
    }
}
