package cn.anitabi.navigator.ui.discovery.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.effectsTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is read from the map once it rests, and that a view of the whole world does not hold up the main thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryMapViewportTest {
    /** Counts what is asked of the map, and notes the threads it is asked on. */
    private class AskedMap(val map: FakeDiscoveryMap) : DiscoveryMapAdapter by map {
        var projections = 0
        val conversions: MutableSet<Thread> = java.util.Collections.synchronizedSet(HashSet<Thread>())

        override fun project(displayCoordinate: GeoPoint): ScreenPoint {
            projections++
            return map.project(displayCoordinate)
        }

        override fun projector(): (GeoPoint) -> ScreenPoint {
            val answer = map.projector()
            return { projections++; answer(it) }
        }

        override fun displayCoordinate(id: String, source: GeoPoint): GeoPoint {
            conversions += Thread.currentThread()
            return map.displayCoordinate(id, source)
        }
    }

    private val tokyo = GeoPoint(35.68, 139.77)
    private val card = DiscoveryMapPadding(bottom = 1_000)
    private val map = AskedMap(FakeDiscoveryMap(DiscoveryCameraPosition(tokyo, 16f))).apply { configure(false, card, 1000, 2000) }
    private val session = DiscoveryMapSession(map) { 0L }
    private val state = DiscoveryMapState().apply { width = 1000; height = 2000 }
    private var points by mutableStateOf(emptyList<DiscoveryMapPoint>())
    private val calculated = mutableListOf<Set<String>>()
    private val events = DiscoveryMapEvents(
        onVisibleIdsChanged = {}, onPointClick = {}, onOverlapClick = {}, onSubjectClick = {}, onCameraChanged = {},
        onManualMove = {}, onUnavailable = { throw AssertionError("The map must not count as broken") },
        onCameraCommandApplied = { _, _ -> }, onViewportInvalidated = {},
        onViewportCalculated = { _, ids -> calculated += ids; true },
    )

    private fun mapTest(body: TestScope.(frame: () -> Unit) -> Unit) = effectsTest(
        content = {
            val scene = DiscoveryMapScene("v1", points, emptySet(), null, false, false, card, DiscoveryViewportToken(), Density(1f))
            val listeners = rememberUpdatedState(events)
            DiscoveryIndexEffect(state, session, scene, listeners)
            DiscoveryViewportEffect(state, session, scene, null, listeners)
        },
        body = body,
    )

    /** Part of the work is done on other threads, for which the clock of the test does not wait. */
    private fun TestScope.waitFor(what: String, frame: () -> Unit, isDone: () -> Boolean) {
        repeat(500) {
            advanceTimeBy(50)
            frame()
            if (isDone()) return
            Thread.sleep(10)
        }
        throw AssertionError("$what did not come")
    }

    /** A place so many pixels east and south of the middle of the part of the map that is seen. */
    private fun place(id: String, east: Double, south: Double): DiscoveryMapPoint {
        val pixels = worldPixels(FakeDiscoveryMap.WORLD_PIXELS, map.camera().zoom)
        val at = tokyo.toWorld().let { WorldPoint(it.x + east / pixels, it.y + south / pixels) }.toGeo()
        return DiscoveryMapPoint(id = id, subjectId = 1, coordinate = at, title = id, colorArgb = 0)
    }

    @Test fun onlyPlacesThatCanBeSeenAreInView() = run {
        points = listOf(place("middle", 0.0, 0.0), place("corner", 499.0, -499.0), place("under the card", 0.0, 501.0), place("beside", 501.0, 0.0))
        mapTest { frame ->
            waitFor("The view", frame) { calculated.isNotEmpty() }
            assertEquals(setOf("middle", "corner"), calculated.single())
            assertEquals(setOf("middle", "corner"), state.viewport.ids)
            val corner = state.viewport.visible.single { it.id == "corner" }.screen
            assertEquals(999f, corner.x, .5f)
            assertEquals(1f, corner.y, .5f)
        }
    }

    @Test fun aFullViewAsksTheMapNoMoreThanAnEmptyOne() {
        points = (0 until 5_000).map { place("p$it", (it % 100 - 50) * 9.0, (it / 100 - 25) * 9.0) }
        mapTest { frame ->
            waitFor("The view", frame) { calculated.isNotEmpty() }
            assertEquals(5_000, calculated.single().size)
            assertTrue("The map answers on the main thread, one place at a time: asked ${map.projections} times", map.projections < 10)
            assertTrue(map.conversions.isNotEmpty())
            map.conversions.forEach { assertNotEquals("Thousands of places are no work for the main thread", Thread.currentThread(), it) }
        }
    }
}
