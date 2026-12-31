package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.region.ApprovedTerritoryClassifier
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MainlandCoverageTest {
    @Test fun missingOrUnverifiedDocumentsNeverYieldAStreetGrant() {
        assertFalse(MainlandCoverage.load { error("missing") }.available)
        for (size in listOf(0, 3_815_498, 3_815_499, 3_815_500)) {
            assertFalse(MainlandCoverage.load { ByteArray(size).inputStream() }.available)
        }
    }

    @Test fun reviewedNationalPolicyIsNotTiedToOneCity() = runBlocking {
        val path = File("src/main/assets", ApprovedTerritoryClassifier.ASSET_PATH)
        assumeTrue("private policy asset absent", path.isFile)
        val mask = MainlandCoverage.load { path.inputStream() }
        assertTrue(mask.available)
        // Public city centres are control inputs, not a list of allowed locations.
        val inland = mapOf(
            "Beijing" to GeoPoint(39.9087,116.3975), "Tianjin" to GeoPoint(39.13,117.20),
            "Shijiazhuang" to GeoPoint(38.04,114.51), "Taiyuan" to GeoPoint(37.87,112.55),
            "Hohhot" to GeoPoint(40.84,111.75), "Shenyang" to GeoPoint(41.80,123.43),
            "Changchun" to GeoPoint(43.89,125.32), "Harbin" to GeoPoint(45.76,126.64),
            "Shanghai" to SampleScene.stop.coordinate, "Nanjing" to GeoPoint(32.05,118.79),
            "Hangzhou" to GeoPoint(30.27,120.16), "Hefei" to GeoPoint(31.86,117.28),
            "Fuzhou" to GeoPoint(26.08,119.30), "Nanchang" to GeoPoint(28.67,115.89),
            "Jinan" to GeoPoint(36.67,117.02), "Zhengzhou" to GeoPoint(34.75,113.63),
            "Wuhan" to GeoPoint(30.59,114.30), "Changsha" to GeoPoint(28.19,112.98),
            "Guangzhou" to GeoPoint(23.13,113.26), "Nanning" to GeoPoint(22.82,108.36),
            "Hainan" to GeoPoint(19.23,109.45), "Chongqing" to GeoPoint(29.56,106.55),
            "Chengdu" to GeoPoint(30.66,104.06), "Guiyang" to GeoPoint(26.58,106.71),
            "Kunming" to GeoPoint(25.04,102.71), "Lhasa" to GeoPoint(29.65,91.13),
            "Xian" to GeoPoint(34.26,108.94), "Lanzhou" to GeoPoint(36.06,103.83),
            "Xining" to GeoPoint(36.62,101.78), "Yinchuan" to GeoPoint(38.47,106.27),
            "Urumqi" to GeoPoint(43.82,87.62),
        )
        assertEquals(31, inland.size)
        for ((city, point) in inland) {
            val shot = camera(16f, point = point)
            val result = mask.check(shot, MainlandCoverage.margins(shot))
            assertEquals(city, Coverage.INSIDE, result.entry)
            assertEquals(city, Coverage.INSIDE, result.keep)
        }
        val route = listOf(GeoPoint(22.531,114.118), GeoPoint(22.219,113.549), GeoPoint(31.01,122.12))
        for (point in route) {
            val zoom = camera(13f, point = point)
            assertNotEquals(Coverage.INSIDE, mask.check(zoom, MainlandCoverage.margins(zoom)).entry)
        }
        for (foreign in SampleScene.destinations.values.drop(1)) {
            val shot = camera(18f, point = foreign.center)
            assertNotEquals(Coverage.INSIDE, mask.check(shot, MainlandCoverage.margins(shot)).keep)
        }
        val start = camera(17f, point = inland.getValue("Shanghai"))
        val end = camera(17f, point = inland.getValue("Hainan"))
        assertNotEquals(Coverage.INSIDE, mask.check(end, MainlandCoverage.margins(end), start).keep)
        val threshold = camera(13f, point = SampleScene.stop.coordinate)
        assertEquals(Coverage.INSIDE, mask.check(threshold, MainlandCoverage.margins(threshold)).entry)
    }
}
