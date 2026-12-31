package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlin.math.pow
import kotlin.math.round
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Replay the same WGS camera and controls as the APK, with independent clocks and native zoom responses. */
class SampleReplayTest {
    private val index = ViewportCoverage.testOnly(listOf(SampleScene.testArea))
    private val reserve = Margins(384f, 192f)
    private var milliseconds = 0L
    private var current = camera(point = SampleScene.stop.coordinate)
    private var selected = true
    private var adjusted = 0
    private var sendsToStreet = 0
    private val rendered = mutableListOf<Alignment>()
    private val live = mutableSetOf<MapLease>()

    private val fake = object : MapHost {
        override fun mount(frame: Frame, camera: CameraSnapshot) {
            assertTrue(live.add(frame.view))
            apply(frame, camera)
        }

        override fun apply(frame: Frame, camera: CameraSnapshot, correction: Alignment?) {
            val street = frame.view.engine == Engine.MAINLAND
            if (street) {
                sendsToStreet++
                assertEquals(Coverage.INSIDE, index.classify(camera.camera.footprint(reserve.keepPx)))
            }
            if (correction != null) adjusted++
            // The second texture has an 18% scale bias and a 12dp origin error on first mount.
            val mounting = frame == page.candidate
            val factor = if (street && mounting) 1.18 * 2.0.pow((correction?.zoomCorrection ?: 0f).toDouble()) else 1.0
            val dx = if (street && mounting) 36f + (correction?.dx ?: 0f) else 0f
            val quality = camera.measure { point ->
                val expected = camera.camera.project(point)
                if (street) ScreenPoint(
                    round(camera.pixel.x + dx + (expected.x - camera.pixel.x) * factor).toFloat(),
                    round(camera.pixel.y + (expected.y - camera.pixel.y) * factor).toFloat(),
                ) else expected
            }
            if (mounting && quality?.acceptable == true) rendered += quality
            page.rendered(frame, RenderProof(true, true, true, true, true, quality))
        }

        override fun commit(view: MapLease, previous: MapLease?) {
            assertTrue(view in live)
            assertNotSame(view, previous)
        }
        override fun release(view: MapLease) { assertTrue(live.remove(view)) }
    }
    private val page: SwitchCoordinator = SwitchCoordinator(fake) { milliseconds }

    private suspend fun send(
        position: DiscoveryCameraPosition, access: Access = grants, forceGlobal: Boolean = false,
        polygons: ViewportCoverage = index,
    ) {
        val before = current
        current = current.copy(position = position, revision = before.revision + 1)
        val token = page.interrupt()
        val checked = polygons.check(current, before.takeIf { page.active?.view?.engine == Engine.MAINLAND }) { reserve }
        page.submit(ViewRequest(current.snapshot(SampleScene.stop.takeIf { selected }), checked, access,
            interaction = Interaction(forceGlobal = forceGlobal)), token)
        milliseconds += 200
        page.tick()
        milliseconds++
        page.tick()
        assertEquals(1, live.size)
        assertTrue(page.selectable)
    }

    @Test fun eastAsiaFiveScreensZoomBackThenSearchAndNoRouteOrLocationDependency() = runBlocking {
        send(SampleScene.overview)
        assertEquals(Engine.GLOBAL, page.active?.view?.engine)
        send(SampleScene.shanghai)
        assertEquals(Engine.MAINLAND, page.active?.view?.engine)
        assertEquals(1, adjusted)
        val pin = current.snapshot(SampleScene.stop)
        assertEquals("TEST_ONLY:1", pin.selectedId)
        selected = false
        repeat(5) {
            val next = current.move(ScreenPoint(980f,500f), ScreenPoint(50f,500f))
            send(next.position)
        }
        val moved = current.position.center
        assertTrue(moved.longitude > SampleScene.stop.coordinate.longitude + .02)
        val middle = current.layout.content.center
        send(current.move(middle, middle, -6f).position)
        assertEquals(Engine.GLOBAL, page.active?.view?.engine)
        assertEquals(moved.longitude, current.position.center.longitude, 1e-9)
        assertEquals(moved.latitude, current.position.center.latitude, 1e-9)
        for (name in listOf("下北泽", "东京", "沼津", "宇治", "台北", "香港", "澳门")) {
            send(SampleScene.shanghai)
            val before = sendsToStreet
            send(requireNotNull(SampleScene.find(name)), forceGlobal = true)
            assertEquals(Engine.GLOBAL, page.active?.view?.engine)
            assertEquals(before, sendsToStreet)
        }
        assertTrue(rendered.all { it.acceptable })
        page.close()
        assertTrue(live.isEmpty())
    }

    @Test fun anUnpromptedFlingAcrossTheBoundaryMustAlsoBeCheckedBeforeDispatch() = runBlocking {
        send(SampleScene.overview)
        for (outside in listOf(GeoPoint(22.52, 114.06), GeoPoint(22.22, 113.55), GeoPoint(31.1, 122.2),
            GeoPoint(30.0, 179.9999), GeoPoint(31.21, 121.63))) {
            send(SampleScene.shanghai)
            val count = sendsToStreet
            send(current.position.copy(center = outside))
            assertEquals(Engine.GLOBAL, page.active?.view?.engine)
            assertEquals(count, sendsToStreet)
        }
        send(SampleScene.shanghai, polygons = ViewportCoverage.unavailable)
        assertEquals(Engine.GLOBAL, page.active?.view?.engine)
        send(SampleScene.shanghai, access = grants.copy(hasMaps = true, online = false))
        assertEquals(Reason.OFFLINE_MAP, page.reason)
        send(SampleScene.shanghai, access = grants.copy(hasMaps = true))
        assertEquals(Engine.GLOBAL, page.active?.view?.engine)
        page.close()
    }
}
