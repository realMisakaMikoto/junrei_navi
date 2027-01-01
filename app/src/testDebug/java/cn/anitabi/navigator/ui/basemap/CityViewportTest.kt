package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.region.ApprovedTerritoryClassifier
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** City centres, synthetic displays and controls only. No device location or SDK data. */
class CityViewportTest {
    private val chengdu = GeoPoint(30.66, 104.06)
    private val shanghai = GeoPoint(31.14, 121.43)

    private fun view(at: GeoPoint, zoom: Float, width: Int = 1000, height: Int = 2160, dpi: Int = 416) =
        camera(zoom, point = at).copy(layout = MapLayout(width, height,
            DiscoveryMapPadding(0, height / 6, 0, height / 8), dpi / 160f, 1))

    private fun reviewed(): ViewportCoverage {
        val file = File("src/main/assets", ApprovedTerritoryClassifier.ASSET_PATH)
        assumeTrue("Private reviewed policy absent", file.isFile)
        return MainlandCoverage.load { file.inputStream() }.also { assertTrue(it.available) }
    }

    @Test fun anInlandProvinceAtPhoneScaleDoesNotNeedAnExtraScreenOnEachSide() = runBlocking {
        val coverage = reviewed()
        val region = view(chengdu, 7f)
        assertEquals(Coverage.INSIDE, coverage.classify(region.footprint(0f)))
        val legacy = 480f * region.layout.density + (600 / region.snapshot().metresPerPixel).toFloat()
        assertEquals(Coverage.MIXED, coverage.classify(region.footprint(legacy)))
        for (zoom in listOf(7f, 8.5f, 10f, 11.25f, 12.9f, 14f, 17f)) {
            for (point in listOf(chengdu, GeoPoint(30.28, 103.83), GeoPoint(31.46, 104.74))) {
                val screen = view(point, zoom)
                val result = coverage.check(screen)
                assertEquals("Sichuan z=$zoom", Coverage.INSIDE, result.entry)
                assertEquals(Coverage.INSIDE, result.keep)
                for (scene in Scene.entries - Scene.PICK_EMPTY) {
                    val request = ViewRequest(screen.snapshot(scene = scene), result, grants)
                    assertEquals(Engine.MAINLAND, request.decide(Engine.GLOBAL).target)
                }
            }
        }
        assertNotEquals(Coverage.INSIDE, coverage.check(view(chengdu, 5f)).entry)
    }

    @Test fun shanghaiCityCanSpanBothTheEstuaryAndTheBayAcrossDisplaySizes() = runBlocking {
        val coverage = reviewed()
        for (zoom in listOf(10f, 10.5f, 11f, 12f)) {
            val screens = listOf(view(shanghai, zoom), view(shanghai, zoom, 1440, 3120, 520),
                view(shanghai, zoom, 1080, 2400, 440))
            for (screen in screens) {
                val result = coverage.check(screen)
                assertEquals("Shanghai z=$zoom width=${screen.layout.width}", Coverage.INSIDE, result.entry)
                assertEquals(Coverage.INSIDE, result.keep)
                assertEquals(Engine.MAINLAND, ViewRequest(screen.snapshot(scene = Scene.DISCOVERY),
                    result, grants).decide(Engine.GLOBAL).target)
            }
        }
        val city = view(shanghai, 10.5f)
        val near = view(SampleScene.stop.coordinate, 17f)
        assertEquals(Coverage.INSIDE, coverage.check(city, near).keep)
        assertEquals(Coverage.INSIDE, coverage.check(near, city).keep)
        // A wider window can bring the outer sea into the request margin at the same zoom.
        assertEquals(Coverage.INSIDE, coverage.check(view(shanghai, 10.5f, 2160, 1000, 416)).entry)
        assertNotEquals(Coverage.INSIDE, coverage.check(view(shanghai, 10f, 2160, 1000, 416)).entry)
        assertNotEquals(Coverage.INSIDE, coverage.check(view(shanghai, 8f)).entry)
    }

    @Test fun citySearchMayCloseTheCardWithoutMovingThePreviousBaiduCamera() = runBlocking {
        val index = reviewed()
        val tokyo = GeoPoint(35.68, 139.69)
        for ((start, end) in listOf(chengdu to shanghai, shanghai to chengdu, shanghai to tokyo)) {
            val before = view(start, 12f)
            val room = before.layout.copy(padding = before.layout.padding.copy(bottom = 960), version = 2)
            val after = view(end, 12f).copy(layout = room, revision = before.revision + 1)
            val checked = index.check(after, before)
            val decision = ViewRequest(after.snapshot(scene = Scene.DISCOVERY), checked, grants)
                .decide(Engine.MAINLAND)
            assertEquals(before.version, checked.permittedPrevious)
            assertEquals(Coverage.MIXED, checked.keep)
            assertTrue(decision.stopCurrent)
            assertEquals(if (end == tokyo) Engine.GLOBAL else Engine.MAINLAND, decision.target)
        }
    }

    @Test fun waterOnlyOpenSeaBordersSpecialAndForeignDestinationsStayOut() = runBlocking {
        val policy = reviewed()
        for (location in listOf(GeoPoint(31.01, 122.12), GeoPoint(31.6, 122.6), GeoPoint(30.3, 123.25),
            GeoPoint(22.531, 114.118), GeoPoint(22.219, 113.549), GeoPoint(25.04, 121.56),
            GeoPoint(25.72, 123.52), GeoPoint(35.66, 139.67), GeoPoint(35.1, 138.86))) {
            val outside = view(location, 13f)
            val result = policy.check(outside, view(shanghai, 10.5f))
            assertNotEquals(Coverage.INSIDE, result.entry)
            assertNotEquals(Coverage.INSIDE, result.keep)
            assertNotEquals(Engine.MAINLAND, ViewRequest(outside.snapshot(), result, grants)
                .decide(Engine.MAINLAND).target)
        }
    }
}
