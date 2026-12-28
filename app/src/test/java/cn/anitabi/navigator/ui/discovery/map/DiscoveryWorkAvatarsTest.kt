package cn.anitabi.navigator.ui.discovery.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic fixtures only. */
class DiscoveryWorkAvatarsTest {
    private val content = ScreenRect(0f, 0f, 1000f, 1000f)
    private val box = ScreenRect(-30f, -30f, 30f, 50f)

    private fun request(
        visible: List<DiscoveryVisibleDot>,
        zoom: Float = 10f,
        representatives: Map<Long, String> = emptyMap(),
        world: Map<String, WorldPoint> = emptyMap(),
        preferred: Set<Long> = emptySet(),
        previous: Set<Long> = emptySet(),
    ) = DiscoveryAvatarRequest(zoom, visible, representatives, world::get, preferred, previous, { box }, content)

    private fun dot(id: String, subject: Long, x: Float, y: Float) = DiscoveryVisibleDot(id, subject, ScreenPoint(x, y))

    @Test fun coversShowOnlyBetweenRegionAndStreetZoom() {
        val visible = listOf(dot("a", 1, 500f, 500f))
        assertTrue(chooseDiscoveryWorkAvatars(request(visible, zoom = 6.9f)).isEmpty())
        assertEquals(1, chooseDiscoveryWorkAvatars(request(visible, zoom = 7f)).size)
        assertEquals(1, chooseDiscoveryWorkAvatars(request(visible, zoom = 13.9f)).size)
        assertTrue(chooseDiscoveryWorkAvatars(request(visible, zoom = 14f)).isEmpty())
    }

    @Test fun oneCoverPerWorkStandsOnItsRepresentative() {
        val visible = listOf(dot("a1", 1, 200f, 200f), dot("a2", 1, 300f, 300f), dot("b1", 2, 700f, 700f))
        val chosen = chooseDiscoveryWorkAvatars(request(visible, representatives = mapOf(1L to "a2")))
        assertEquals(listOf(DiscoveryWorkAvatar(1, "a2", ScreenPoint(300f, 300f)), DiscoveryWorkAvatar(2, "b1", ScreenPoint(700f, 700f))), chosen)
    }

    @Test fun anOffScreenRepresentativeIsReplacedByTheMemberNearestIt() {
        val visible = listOf(dot("far", 1, 200f, 200f), dot("near", 1, 800f, 800f))
        val world = mapOf("rep" to WorldPoint(.9, .9), "far" to WorldPoint(.1, .1), "near" to WorldPoint(.8, .8))
        val chosen = chooseDiscoveryWorkAvatars(request(visible, representatives = mapOf(1L to "rep"), world = world))
        assertEquals("near", chosen.single().anchorId)
    }

    @Test fun preferredThenPreviousThenLargerWorksWinCollisions() {
        // All three stand on the same spot, so only one cover fits.
        val crowd = listOf(dot("big1", 1, 500f, 500f), dot("big2", 1, 500f, 500f), dot("old", 2, 500f, 500f), dot("mine", 3, 500f, 500f))
        assertEquals(1L, chooseDiscoveryWorkAvatars(request(crowd)).single().subjectId)
        assertEquals(2L, chooseDiscoveryWorkAvatars(request(crowd, previous = setOf(2))).single().subjectId)
        assertEquals(3L, chooseDiscoveryWorkAvatars(request(crowd, previous = setOf(2), preferred = setOf(3))).single().subjectId)
    }

    @Test fun coverAndItsLabelStayClearOfTheTripPill() {
        val visible = listOf(dot("pill", 1, 200f, 700f), dot("clear", 2, 650f, 700f))
        val pill = ScreenRect(100f, 741f, 360f, 798f)
        val chosen = chooseDiscoveryWorkAvatars(request(visible).copy(controls = listOf(pill)))
        assertEquals("clear", chosen.single().anchorId)
    }

    @Test fun coversMustFitInsideTheContentAndAreCapped() {
        assertTrue(chooseDiscoveryWorkAvatars(request(listOf(dot("edge", 1, 10f, 500f)))).isEmpty())
        val grid = List(100) { dot("p$it", it.toLong(), 50f + (it % 10) * 95f, 50f + (it / 10) * 95f) }
        assertEquals(DISCOVERY_AVATAR_LIMIT, chooseDiscoveryWorkAvatars(request(grid)).size)
    }

    @Test fun markerIdsRoundTripToWhatTheyOpen() {
        assertEquals(DiscoveryMarkerTarget.Work(42), discoveryMarkerTarget(workMarkerId(42)))
        assertEquals(DiscoveryMarkerTarget.Place("subject::7"), discoveryMarkerTarget(pointMarkerId("subject::7")))
        assertNull(discoveryMarkerTarget("work:x"))
        assertNull(discoveryMarkerTarget("point:"))
        assertNull(discoveryMarkerTarget("__user_location"))
    }

    @Test fun highlightsPutTheOpenPlaceThenVisibleOnesFirst() {
        val selected = (0 until 100).map { "s%03d".format(it) }.toSet()
        val ids = discoveryHighlightIds("open", selected, visibleIds = setOf("s099"))
        assertEquals(DISCOVERY_HIGHLIGHT_LIMIT, ids.size)
        assertEquals(listOf("open", "s099", "s000"), ids.take(3))
        assertEquals(listOf("open"), discoveryHighlightIds("open", emptySet(), emptySet()))
        assertTrue(discoveryHighlightIds(null, emptySet(), emptySet()).isEmpty())
    }

    @Test fun loneDotsAvoidNeighboursAndCovers() {
        val visible = listOf(dot("pair1", 1, 100f, 100f), dot("pair2", 1, 105f, 100f), dot("lone", 1, 400f, 400f),
            dot("covered", 1, 700f, 700f))
        val lone = isolatedDiscoveryDots(visible, minGapPx = 20f, blocked = listOf(ScreenRect(650f, 650f, 750f, 750f)), limit = 10)
        assertEquals(listOf("lone"), lone.map { it.id })
        assertTrue(isolatedDiscoveryDots(visible, 0f, emptyList(), 10).isEmpty())
    }
}
