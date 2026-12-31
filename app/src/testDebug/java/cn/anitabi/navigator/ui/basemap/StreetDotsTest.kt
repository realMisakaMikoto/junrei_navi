package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StreetDotsTest {
    private val origin = SampleScene.stop.coordinate
    private val camera = BusinessCamera(SampleScene.shanghai,
        MapLayout(1000, 2000, DiscoveryMapPadding(bottom = 1000), 2f, 3), 1)

    @Test fun fiftyThousandInputsProjectOnlyThePaddedViewportAndRetainEveryOverlappingId() = runBlocking {
        val nearby = 513
        val points = List(50_000) { i ->
            val p = if (i < nearby) origin else GeoPoint(35.0, 139.0 + i * .00001)
            DiscoveryDotInput("p" + i.toString().padStart(5, '0'), 1L, p, i)
        }
        val index = DiscoverySpatialIndex(DiscoveryIndexKey("fixture"), points.map { IndexedDiscoveryPoint(it.id, it.displayCoordinate) })
        val source = DiscoveryDotSnapshot.build(points)
        val calls = mutableListOf<Int>()
        val pixel = ScreenPoint(506f, 491f)
        val frame = streetDots(camera, index, source) { batch ->
            calls += batch.size
            assertTrue(batch.all { it == origin })
            batch.map { pixel }
        }
        assertEquals(listOf(256, 256, 1), calls)
        assertEquals(nearby, frame.points.size)
        assertEquals("p00000", frame.points.first().id)
        assertEquals("p00512", frame.points.last().id)
        val metadata = points.take(nearby).associate { it.id to DiscoveryMapPoint(it.id, 1, origin, it.id, it.colorArgb) }
        val visible = frame.visible(camera.layout.content, metadata)
        assertEquals(nearby, visible.size)
        assertTrue(visible.all { it.screen == pixel })
        val hits = resolveDiscoveryTap(pixel, frame.points, 8f, 48f, 0f) as DiscoveryTapResult.Overlap
        assertEquals(points.take(nearby).map { it.id }.reversed(), hits.ids)
        assertEquals(DiscoveryTapResult.None, resolveDiscoveryTap(ScreenPoint(560f, 490f), frame.points, 8f, 48f, 0f))
    }

    @Test fun aMissingProjectionRejectsTheBatchAndCannotDropOneSelectablePoint() {
        val index = DiscoverySpatialIndex(DiscoveryIndexKey("fixture"), listOf(IndexedDiscoveryPoint("a", origin)))
        val dots = DiscoveryDotSnapshot.build(listOf(DiscoveryDotInput("a", 1, origin, 1)))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { streetDots(camera, index, dots) { listOf(null) } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { streetDots(camera, index, dots) { listOf(ScreenPoint(Float.NaN, 0f)) } }
        }
    }
}
